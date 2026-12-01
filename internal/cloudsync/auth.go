package cloudsync

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"
)

// identity is what this instance stores to stay signed in. It lives in a file
// next to the database, not in it, so a copied or exported database never
// carries the account token and a restored copy never borrows a device id.
type identity struct {
	DeviceID     string `json:"device_id"`
	UID          string `json:"uid"`
	Email        string `json:"email"`
	RefreshToken string `json:"refresh_token"`
}

func loadIdentity(path string) (identity, error) {
	var id identity
	b, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		return id, nil
	}
	if err != nil {
		return id, err
	}
	return id, json.Unmarshal(b, &id)
}

func saveIdentity(path string, id identity) error {
	b, err := json.MarshalIndent(id, "", "  ")
	if err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, b, 0600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

// tokenSource hands out a Firebase ID token for the signed-in account.
type tokenSource interface {
	token(ctx context.Context) (string, error)
}

// firebaseAuth exchanges a Google sign-in for a Firebase account and keeps its
// ID token fresh from the stored refresh token.
type firebaseAuth struct {
	apiKey       string
	identityURL  string // https://identitytoolkit.googleapis.com/v1
	tokenURL     string // https://securetoken.googleapis.com/v1/token
	http         *http.Client
	mu           sync.Mutex
	refreshToken string
	idToken      string
	expires      time.Time
}

var errSignedOut = errors.New("cloudsync: not signed in")

func (a *firebaseAuth) token(ctx context.Context) (string, error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.refreshToken == "" {
		return "", errSignedOut
	}
	if a.idToken != "" && time.Now().Before(a.expires.Add(-2*time.Minute)) {
		return a.idToken, nil
	}
	form := url.Values{"grant_type": {"refresh_token"}, "refresh_token": {a.refreshToken}}
	var out struct {
		IDToken      string `json:"id_token"`
		RefreshToken string `json:"refresh_token"`
		ExpiresIn    string `json:"expires_in"`
	}
	if err := postForm(ctx, a.http, a.tokenURL+"?key="+a.apiKey, form, &out); err != nil {
		return "", err
	}
	a.idToken, a.refreshToken = out.IDToken, out.RefreshToken
	a.expires = time.Now().Add(seconds(out.ExpiresIn))
	return a.idToken, nil
}

// signInWithGoogle exchanges a Google ID token (from the phone's account
// picker or from the device-code flow) for a Firebase account.
func (a *firebaseAuth) signInWithGoogle(ctx context.Context, googleIDToken string) (identity, error) {
	body := map[string]any{
		"postBody":          "id_token=" + url.QueryEscape(googleIDToken) + "&providerId=google.com",
		"requestUri":        "http://localhost",
		"returnSecureToken": true,
	}
	var out struct {
		LocalID      string `json:"localId"`
		Email        string `json:"email"`
		IDToken      string `json:"idToken"`
		RefreshToken string `json:"refreshToken"`
		ExpiresIn    string `json:"expiresIn"`
	}
	if err := postJSON(ctx, a.http, a.identityURL+"/accounts:signInWithIdp?key="+a.apiKey, body, &out); err != nil {
		return identity{}, err
	}
	a.mu.Lock()
	a.refreshToken, a.idToken = out.RefreshToken, out.IDToken
	a.expires = time.Now().Add(seconds(out.ExpiresIn))
	a.mu.Unlock()
	return identity{UID: out.LocalID, Email: out.Email, RefreshToken: out.RefreshToken}, nil
}

func (a *firebaseAuth) set(refreshToken string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.refreshToken, a.idToken = refreshToken, ""
}

func seconds(s string) time.Duration {
	n, _ := strconv.Atoi(s)
	if n <= 0 {
		n = 3600
	}
	return time.Duration(n) * time.Second
}

// DeviceCode is what the owner types on another device to sign this one in.
type DeviceCode struct {
	UserCode        string `json:"user_code"`
	VerificationURL string `json:"verification_url"`
	ExpiresIn       int    `json:"expires_in"`
	deviceCode      string
	interval        int
}

// googleDevice runs Google's sign-in for devices without a browser (the flow
// TVs use), for the Home Assistant add-on.
type googleDevice struct {
	clientID     string
	clientSecret string
	codeURL      string // https://oauth2.googleapis.com/device/code
	tokenURL     string // https://oauth2.googleapis.com/token
	http         *http.Client
}

func (g *googleDevice) start(ctx context.Context) (DeviceCode, error) {
	var out struct {
		DeviceCode      string `json:"device_code"`
		UserCode        string `json:"user_code"`
		VerificationURL string `json:"verification_url"`
		ExpiresIn       int    `json:"expires_in"`
		Interval        int    `json:"interval"`
	}
	form := url.Values{"client_id": {g.clientID}, "scope": {"openid email"}}
	if err := postForm(ctx, g.http, g.codeURL, form, &out); err != nil {
		return DeviceCode{}, err
	}
	return DeviceCode{UserCode: out.UserCode, VerificationURL: out.VerificationURL, ExpiresIn: out.ExpiresIn,
		deviceCode: out.DeviceCode, interval: out.Interval}, nil
}

// wait polls until the owner approves, refuses or the code expires, and
// returns the Google ID token.
func (g *googleDevice) wait(ctx context.Context, dc DeviceCode) (string, error) {
	interval := time.Duration(max(dc.interval, 5)) * time.Second
	deadline := time.Now().Add(time.Duration(dc.ExpiresIn) * time.Second)
	form := url.Values{
		"client_id":     {g.clientID},
		"client_secret": {g.clientSecret},
		"device_code":   {dc.deviceCode},
		"grant_type":    {"urn:ietf:params:oauth:grant-type:device_code"},
	}
	for time.Now().Before(deadline) {
		select {
		case <-ctx.Done():
			return "", ctx.Err()
		case <-time.After(interval):
		}
		var out struct {
			IDToken string `json:"id_token"`
		}
		err := postForm(ctx, g.http, g.tokenURL, form, &out)
		var he *httpError
		if errors.As(err, &he) && strings.Contains(he.body, "authorization_pending") {
			continue
		}
		if errors.As(err, &he) && strings.Contains(he.body, "slow_down") {
			interval += 5 * time.Second
			continue
		}
		if err != nil {
			return "", err
		}
		if out.IDToken == "" {
			return "", errors.New("cloudsync: Google returned no ID token")
		}
		return out.IDToken, nil
	}
	return "", errors.New("cloudsync: the sign-in code expired")
}

type httpError struct {
	status string
	body   string
}

func (e *httpError) Error() string {
	return "cloudsync: " + e.status + ": " + truncate(e.body, 300)
}

func postForm(ctx context.Context, c *http.Client, u string, form url.Values, out any) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, u, strings.NewReader(form.Encode()))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	return do(c, req, out)
}

func postJSON(ctx context.Context, c *http.Client, u string, body any, out any) error {
	b, err := json.Marshal(body)
	if err != nil {
		return err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, u, strings.NewReader(string(b)))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	return do(c, req, out)
}

func do(c *http.Client, req *http.Request, out any) error {
	resp, err := c.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(resp.Body)
	if err != nil {
		return err
	}
	if resp.StatusCode != http.StatusOK {
		return &httpError{status: resp.Status, body: string(raw)}
	}
	if err := json.Unmarshal(raw, out); err != nil {
		return fmt.Errorf("cloudsync: %s: %w", req.URL.Host, err)
	}
	return nil
}
