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
	"sync/atomic"
	"time"

	"github.com/go-chi/chi/v5"
	"github.com/vsimakhin/web-logbook/internal/cloudsync"
	"github.com/vsimakhin/web-logbook/internal/models"
)

var (
	syncConfigFile string
	localToken     string
	cloudSyncPtr   atomic.Pointer[cloudsync.Engine] // nil while sync is off or still starting
)

func syncEngine() *cloudsync.Engine { return cloudSyncPtr.Load() }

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
	cloudsync.Background.Store(localToken != "") // only the phone app has one, and it says when it is on screen
	start := func() error {
		e, err := cloudsync.New(context.Background(), app.db.DB, app.config.db.dsn+".sync-account.json", cfg, app.infoLog.Printf, onApplied)
		if err != nil {
			return err
		}
		cloudSyncPtr.Store(e)
		app.infoLog.Printf("cloud sync on as %q\n", cfg.DeviceName)
		go e.Run(context.Background())
		return nil
	}
	// Called before upstream's background distance cache starts: that cache
	// keeps a read open while it reads more, so a schema change queued between
	// them stalls both until the busy timeout. If setting up still fails, it is
	// tried again in the background instead of leaving sync off.
	if err = start(); err == nil {
		return
	}
	go func() {
		for wait := 5 * time.Second; err != nil; wait = min(2*wait, 5*time.Minute) {
			app.errorLog.Printf("cloud sync: %v (trying again in %v)\n", err, wait)
			time.Sleep(wait)
			err = start()
		}
	}()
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
		// Sync now and the phone's foreground signal decide themselves whether to sync.
		if r.URL.Path == "/api/sync/now" || r.URL.Path == "/api/sync/foreground" {
			return
		}
		if e := syncEngine(); e != nil && r.Method != http.MethodGet && r.Method != http.MethodOptions {
			e.Kick()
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
		r.Post("/foreground", app.HandlerApiSyncForeground)
		r.Get("/conflicts", app.HandlerApiSyncConflicts)
		r.Post("/conflicts/{uuid}", app.HandlerApiSyncResolve)
	})
}

// syncOn returns the engine, or answers 404 when sync is off or still starting.
func syncOn(w http.ResponseWriter) *cloudsync.Engine {
	e := syncEngine()
	if e == nil {
		http.Error(w, "cloud sync is not configured", http.StatusNotFound)
	}
	return e
}

func (app *application) HandlerApiSyncStatus(w http.ResponseWriter, r *http.Request) {
	cloudSync := syncEngine()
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
	cloudSync := syncOn(w)
	if cloudSync == nil {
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
	cloudSync := syncOn(w)
	if cloudSync == nil {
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
	cloudSync := syncOn(w)
	if cloudSync == nil {
		return
	}
	if err := cloudSync.SignOut(r.Context()); err != nil {
		app.handleError(w, err)
		return
	}
	app.writeOkResponse(w, "Signed out")
}

func (app *application) HandlerApiSyncNow(w http.ResponseWriter, r *http.Request) {
	cloudSync := syncOn(w)
	if cloudSync == nil {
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

// HandlerApiSyncForeground takes true when the phone app comes on screen and false when it leaves:
// it syncs before it answers on return, and skips the minute rounds while away (fork).
func (app *application) HandlerApiSyncForeground(w http.ResponseWriter, r *http.Request) {
	var on bool
	if err := json.NewDecoder(r.Body).Decode(&on); err != nil {
		app.writeErrorResponse(w, http.StatusBadRequest, err.Error())
		return
	}
	cloudsync.Background.Store(!on) // also when sync is still starting
	cloudSync := syncOn(w)
	if cloudSync == nil {
		return
	}
	if on {
		cloudSync.Reconnect()
		app.HandlerApiSyncNow(w, r)
		return
	}
	app.writeOkResponse(w, "OK")
}

func (app *application) HandlerApiSyncConflicts(w http.ResponseWriter, r *http.Request) {
	cloudSync := syncOn(w)
	if cloudSync == nil {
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
	cloudSync := syncOn(w)
	if cloudSync == nil {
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
