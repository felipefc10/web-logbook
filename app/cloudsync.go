package main

// Cloud sync (fork addition): keeps this instance and the Android app in step
// through Firestore. Everything lives in this file and internal/cloudsync, so
// upstream rebases only meet three one-line hooks (main.go, routes.go).

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"flag"
	"net/http"
	"os"
	"time"

	"github.com/go-chi/chi/v5"
	"github.com/vsimakhin/web-logbook/internal/cloudsync"
	"github.com/vsimakhin/web-logbook/internal/models"
)

var (
	syncConfigFile string
	localToken     string
	cloudSync      *cloudsync.Engine // nil when sync is off
)

func init() {
	flag.StringVar(&syncConfigFile, "sync-config", "", "JSON file with the Firebase settings that turn on cloud sync (default empty - sync off)")
	flag.StringVar(&localToken, "local-token", "", "Require this value in the X-Local-Token header on every request (used by the Android app)")
}

// startCloudSync turns sync on when -sync-config is given (SQLite only).
func (app *application) startCloudSync() {
	if syncConfigFile == "" {
		return
	}
	if app.config.db.engine != "sqlite" {
		app.warningLog.Println("cloud sync works with SQLite only, it stays off")
		return
	}
	b, err := os.ReadFile(syncConfigFile)
	if err != nil {
		app.errorLog.Printf("cloud sync config: %v\n", err)
		return
	}
	var cfg cloudsync.Config
	if err := json.Unmarshal(b, &cfg); err != nil {
		app.errorLog.Printf("cloud sync config: %v\n", err)
		return
	}
	onApplied := func() {
		models.ClearDataCaches()
		if s, err := app.db.GetSettings(); err == nil {
			app.timeFieldsAutoFormat = s.TimeFieldsAutoFormat
		}
	}
	e, err := cloudsync.New(context.Background(), app.db.DB, app.config.db.dsn+".sync-account.json", cfg, app.infoLog.Printf, onApplied)
	if err != nil {
		app.errorLog.Printf("cloud sync: %v\n", err)
		return
	}
	cloudSync = e
	go e.Run(context.Background())
	app.infoLog.Printf("cloud sync on as %q\n", cfg.DeviceName)
}

// cloudSyncMiddleware checks the Android app's local token and asks for a
// sync after every change made through the API.
func (app *application) cloudSyncMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if localToken != "" && subtle.ConstantTimeCompare([]byte(r.Header.Get("X-Local-Token")), []byte(localToken)) != 1 {
			http.Error(w, "forbidden", http.StatusForbidden)
			return
		}
		next.ServeHTTP(w, r)
		if cloudSync != nil && r.Method != http.MethodGet && r.Method != http.MethodOptions {
			cloudSync.Kick()
		}
	})
}

func (app *application) cloudSyncRoutes(r chi.Router) {
	r.Route("/sync", func(r chi.Router) {
		r.Get("/status", app.HandlerApiSyncStatus)
		r.Post("/signin", app.HandlerApiSyncSignIn)
		r.Post("/device-signin", app.HandlerApiSyncDeviceSignIn)
		r.Post("/signout", app.HandlerApiSyncSignOut)
		r.Post("/now", app.HandlerApiSyncNow)
		r.Get("/conflicts", app.HandlerApiSyncConflicts)
		r.Post("/conflicts/{uuid}", app.HandlerApiSyncResolve)
	})
}

func syncOff(w http.ResponseWriter) bool {
	if cloudSync == nil {
		http.Error(w, "cloud sync is not configured", http.StatusNotFound)
		return true
	}
	return false
}

func (app *application) HandlerApiSyncStatus(w http.ResponseWriter, r *http.Request) {
	if cloudSync == nil {
		app.writeJSON(w, http.StatusOK, map[string]bool{"enabled": false})
		return
	}
	s, err := cloudSync.Status(r.Context())
	if err != nil {
		app.handleError(w, err)
		return
	}
	app.writeJSON(w, http.StatusOK, struct {
		Enabled bool `json:"enabled"`
		cloudsync.Status
	}{true, s})
}

func (app *application) HandlerApiSyncSignIn(w http.ResponseWriter, r *http.Request) {
	if syncOff(w) {
		return
	}
	var req struct {
		IDToken string `json:"id_token"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		app.handleError(w, err)
		return
	}
	if err := cloudSync.SignInWithGoogle(r.Context(), req.IDToken); err != nil {
		app.handleError(w, err)
		return
	}
	app.writeOkResponse(w, "Signed in")
}

func (app *application) HandlerApiSyncDeviceSignIn(w http.ResponseWriter, r *http.Request) {
	if syncOff(w) {
		return
	}
	dc, err := cloudSync.StartDeviceSignIn(r.Context())
	if err != nil {
		app.handleError(w, err)
		return
	}
	app.writeJSON(w, http.StatusOK, dc)
}

func (app *application) HandlerApiSyncSignOut(w http.ResponseWriter, r *http.Request) {
	if syncOff(w) {
		return
	}
	if err := cloudSync.SignOut(r.Context()); err != nil {
		app.handleError(w, err)
		return
	}
	app.writeOkResponse(w, "Signed out")
}

func (app *application) HandlerApiSyncNow(w http.ResponseWriter, r *http.Request) {
	if syncOff(w) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 2*time.Minute)
	defer cancel()
	if err := cloudSync.Sync(ctx); err != nil {
		app.writeErrorResponse(w, http.StatusBadGateway, err.Error())
		return
	}
	app.writeOkResponse(w, "Synced")
}

func (app *application) HandlerApiSyncConflicts(w http.ResponseWriter, r *http.Request) {
	if syncOff(w) {
		return
	}
	list, err := cloudSync.Conflicts(r.Context())
	if err != nil {
		app.handleError(w, err)
		return
	}
	app.writeJSON(w, http.StatusOK, list)
}

func (app *application) HandlerApiSyncResolve(w http.ResponseWriter, r *http.Request) {
	if syncOff(w) {
		return
	}
	var req struct {
		Keep string `json:"keep"` // "winner" or "loser"
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		app.handleError(w, err)
		return
	}
	if err := cloudSync.Resolve(r.Context(), chi.URLParam(r, "uuid"), req.Keep); err != nil {
		app.handleError(w, err)
		return
	}
	app.writeOkResponse(w, "Conflict resolved")
}
