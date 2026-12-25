package cloudsync

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/google/uuid"
)

// Config comes from the -sync-config file. Firebase web API keys and OAuth
// client ids are not secrets, but they belong to one installation, so they are
// kept out of the code.
type Config struct {
	APIKey             string `json:"api_key"`
	ProjectID          string `json:"project_id"`
	GoogleClientID     string `json:"google_client_id"`     // "TVs and limited input" client, for the device flow
	GoogleClientSecret string `json:"google_client_secret"` // of that client
	DeviceName         string `json:"device_name"`          // shown in conflicts, e.g. "Phone"

	// Endpoints, overridden only by tests (Firestore emulator).
	FirestoreURL string `json:"-"`
	IdentityURL  string `json:"-"`
	TokenURL     string `json:"-"`
}

const (
	pageSize  = 300
	pushChunk = 200
	maxRow    = 900_000 // Firestore documents hold up to 1 MiB
	interval  = time.Minute
	debounce  = 3 * time.Second
)

// Background skips the minute rounds while the phone app is not on screen: Android blocks its
// network then, so they would only fail and show "Offline" when it comes back.
var Background atomic.Bool

// Engine runs the sync for one database.
type Engine struct {
	db        *sql.DB
	cfg       Config
	idPath    string
	logf      func(string, ...any)
	onApplied func()

	conns  *connections
	fs     *firestore
	auth   *firebaseAuth
	ts     tokenSource
	device *googleDevice

	idMu sync.Mutex
	id   identity

	run    sync.Mutex                         // one sync cycle at a time
	cancel atomic.Pointer[context.CancelFunc] // ends the latest cycle
	kick   chan struct{}

	stMu      sync.Mutex
	syncing   bool
	lastErr   string
	oversize  []string
	signingIn *DeviceCode
	applied   int64 // pages that changed local data, so screens know to reload
}

// New prepares the database (tables and triggers) and loads the stored account.
// accountFile is where the account token and device id are kept.
func New(ctx context.Context, db *sql.DB, accountFile string, cfg Config, logf func(string, ...any), onApplied func()) (*Engine, error) {
	if cfg.DeviceName == "" {
		cfg.DeviceName = "Web Logbook"
	}
	conns := &connections{}
	conns.Store(http.DefaultTransport.(*http.Transport).Clone())
	httpc := &http.Client{Timeout: 60 * time.Second, Transport: conns}
	e := &Engine{
		conns: conns,
		db:    db, cfg: cfg, idPath: accountFile, logf: logf, onApplied: onApplied,
		fs:   &firestore{base: or(cfg.FirestoreURL, "https://firestore.googleapis.com/v1"), project: cfg.ProjectID, http: httpc},
		auth: &firebaseAuth{apiKey: cfg.APIKey, identityURL: or(cfg.IdentityURL, "https://identitytoolkit.googleapis.com/v1"), tokenURL: or(cfg.TokenURL, "https://securetoken.googleapis.com/v1/token"), http: httpc},
		device: &googleDevice{clientID: cfg.GoogleClientID, clientSecret: cfg.GoogleClientSecret,
			codeURL: "https://oauth2.googleapis.com/device/code", tokenURL: "https://oauth2.googleapis.com/token", http: httpc},
		kick: make(chan struct{}, 1),
	}
	e.ts = e.auth
	if err := install(ctx, db); err != nil {
		return nil, err
	}
	id, err := loadIdentity(accountFile)
	if err != nil {
		return nil, fmt.Errorf("cloudsync: account file: %w", err)
	}
	if id.DeviceID == "" {
		id.DeviceID = uuid.NewString()
		if err := saveIdentity(accountFile, id); err != nil {
			return nil, fmt.Errorf("cloudsync: account file: %w", err)
		}
	}
	e.id = id
	e.auth.set(id.RefreshToken)
	return e, nil
}

func or(a, b string) string {
	if a != "" {
		return a
	}
	return b
}

// Reconnect is for when the phone app comes back on screen. Connections from before may have died
// while the phone slept, and a request on a dead one hangs until the client's timeout. So the next
// cycle connects anew, and one still under way ends here.
func (e *Engine) Reconnect() {
	e.conns.renew()
	if cancel := e.cancel.Load(); cancel != nil {
		(*cancel)()
	}
}

// connections carries the engine's requests. Closing idle connections would not be enough to leave
// dead ones: HTTP/2 keeps one for reuse when the request on it was cancelled.
type connections struct{ atomic.Pointer[http.Transport] }

func (c *connections) RoundTrip(r *http.Request) (*http.Response, error) {
	return c.Load().RoundTrip(r)
}

// renew makes every request from now on use a new connection.
func (c *connections) renew() {
	old := c.Load()
	c.Store(old.Clone())
	old.CloseIdleConnections()
}

// Run syncs every minute and at the start (unless in the background), and shortly after each Kick, until ctx ends.
func (e *Engine) Run(ctx context.Context) {
	t := time.NewTicker(interval)
	defer t.Stop()
	if !Background.Load() {
		e.Kick()
	}
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
			if Background.Load() {
				continue
			}
		case <-e.kick:
			select {
			case <-ctx.Done():
				return
			case <-time.After(debounce):
			}
		}
		if err := e.Sync(ctx); err != nil {
			e.logf("sync: %v", err)
		}
	}
}

// Kick asks for a sync soon, e.g. after a local change.
func (e *Engine) Kick() {
	select {
	case e.kick <- struct{}{}:
	default:
	}
}

// Sync runs one full cycle now: pull (detecting conflicts) then push.
func (e *Engine) Sync(ctx context.Context) error {
	e.run.Lock()
	defer e.run.Unlock()
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	e.cancel.Store(&cancel)
	e.setSyncing(true)
	err := e.cycle(ctx)
	e.setSyncing(false)
	e.stMu.Lock()
	e.lastErr = ""
	if err != nil && !errors.Is(err, errSignedOut) {
		e.lastErr = err.Error()
	}
	e.stMu.Unlock()
	if errors.Is(err, errSignedOut) {
		return nil
	}
	return err
}

func (e *Engine) setSyncing(v bool) {
	e.stMu.Lock()
	e.syncing = v
	e.stMu.Unlock()
}

func (e *Engine) identity() identity {
	e.idMu.Lock()
	defer e.idMu.Unlock()
	return e.id
}

func (e *Engine) cycle(ctx context.Context) error {
	id := e.identity()
	if id.UID == "" {
		return errSignedOut
	}
	token, err := e.ts.token(ctx)
	if err != nil {
		return err
	}
	if err := e.join(ctx); err != nil {
		return err
	}
	if err := e.fillNewColumns(ctx, token, id); err != nil {
		return err
	}
	// A push refused because another instance wrote the row first is retried
	// after pulling that write, which is where conflicts are detected.
	for round := 0; round < 3; round++ {
		if err := e.pull(ctx, token, id); err != nil {
			return err
		}
		retry, err := e.push(ctx, token, id)
		if err != nil {
			return err
		}
		if !retry {
			break
		}
	}
	_, err = e.db.ExecContext(ctx, `UPDATE cloudsync_state SET joined = 1, join_mode = '', last_ok = ? WHERE id = 1`, time.Now().UnixMilli())
	return err
}

// join runs once per account: it backs up the database, then queues every
// local row. A device with no flights takes the cloud copy silently; a device
// with flights merges, and rows that differ become conflicts for the owner.
func (e *Engine) join(ctx context.Context) error {
	var joined int
	var mode string
	if err := e.db.QueryRowContext(ctx, `SELECT joined, join_mode FROM cloudsync_state WHERE id = 1`).Scan(&joined, &mode); err != nil {
		return err
	}
	if joined == 1 || mode != "" {
		return nil
	}
	var flights int
	if err := e.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM logbook`).Scan(&flights); err != nil {
		return err
	}
	mode = "merge"
	if flights == 0 {
		mode = "fresh"
	} else {
		backup := strings.TrimSuffix(e.idPath, ".sync-account.json") + ".pre-sync-" + time.Now().Format("20060102-150405") + ".sql"
		if _, err := e.db.ExecContext(ctx, `VACUUM INTO ?`, backup); err != nil {
			return fmt.Errorf("cloudsync: backup before first sync: %w", err)
		}
		e.logf("sync: database backed up to %s before the first sync", backup)
	}
	tx, err := e.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if mode == "fresh" {
		// Nothing here worth a conflict yet (default settings and the like).
		if _, err := tx.ExecContext(ctx, `DELETE FROM cloudsync_outbox`); err != nil {
			return err
		}
	}
	for _, t := range syncedTables {
		// changed_at 0: on a row both sides have, the cloud version is newer.
		q := fmt.Sprintf(`INSERT OR IGNORE INTO cloudsync_outbox (tbl, pk, changed_at) SELECT '%s', CAST(%s AS TEXT), 0 FROM %s`, t.name, t.pk, t.name)
		if _, err := tx.ExecContext(ctx, q); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE cloudsync_state SET join_mode = ?, cursor_time = '', cursor_name = '' WHERE id = 1`, mode); err != nil {
		return err
	}
	return tx.Commit()
}

type conflictRec struct {
	t                       table
	pk                      string
	winDev, loseDev         string
	winChanged, loseChanged int64
	winData, loseData       Row
}

func (e *Engine) pull(ctx context.Context, token string, id identity) error {
	for {
		var curTime, curName, mode string
		err := e.db.QueryRowContext(ctx, `SELECT cursor_time, cursor_name, join_mode FROM cloudsync_state WHERE id = 1`).Scan(&curTime, &curName, &mode)
		if err != nil {
			return err
		}
		docs, err := e.fs.changesAfter(ctx, token, id.UID, curTime, curName, pageSize)
		if err != nil {
			return err
		}
		if len(docs) == 0 {
			return nil
		}
		applied, err := e.applyPage(ctx, docs, id.DeviceID, mode == "fresh")
		if err != nil {
			return err
		}
		if applied {
			e.noteApplied()
		}
		if len(docs) < pageSize {
			return nil
		}
	}
}

// noteApplied tells the screens and the caches that sync changed local data.
func (e *Engine) noteApplied() {
	e.stMu.Lock()
	e.applied++
	e.stMu.Unlock()
	if e.onApplied != nil {
		e.onApplied()
	}
}

func (e *Engine) applyPage(ctx context.Context, docs []remoteDoc, myDevice string, fresh bool) (bool, error) {
	tx, err := e.db.BeginTx(ctx, nil)
	if err != nil {
		return false, err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `UPDATE cloudsync_state SET applying = 1 WHERE id = 1`); err != nil {
		return false, err
	}
	applied := false
	var conflicts []conflictRec
	for _, d := range docs {
		t, ok := tableByName(d.table)
		if !ok {
			continue // a table from a newer version; skipped, not fatal
		}
		var base string
		err := tx.QueryRowContext(ctx, `SELECT hash FROM cloudsync_seen WHERE tbl = ? AND pk = ?`, d.table, d.pk).Scan(&base)
		if err != nil && err != sql.ErrNoRows {
			return false, err
		}
		if _, err := tx.ExecContext(ctx, `INSERT OR REPLACE INTO cloudsync_seen (tbl, pk, update_time, hash) VALUES (?, ?, ?, ?)`,
			d.table, d.pk, d.updateTime, rowHash(d.data)); err != nil {
			return false, err
		}
		if d.device == myDevice {
			continue // our own write coming back
		}
		var pending sql.NullInt64
		err = tx.QueryRowContext(ctx, `SELECT changed_at FROM cloudsync_outbox WHERE tbl = ? AND pk = ?`, d.table, d.pk).Scan(&pending)
		if err != nil && err != sql.ErrNoRows {
			return false, err
		}
		local, err := readRow(ctx, tx, t, d.pk)
		if err != nil {
			return false, err
		}
		// A queued change that left the synced content as it was (a login
		// change, an edit undone) is no edit: the remote version just applies.
		if pending.Valid && base != "" && unedited(t, local, d.data, base) {
			if _, err := tx.ExecContext(ctx, `DELETE FROM cloudsync_outbox WHERE tbl = ? AND pk = ?`, d.table, d.pk); err != nil {
				return false, err
			}
			pending.Valid = false
		}
		if !pending.Valid {
			if err := applyRemote(ctx, tx, t, d, local); err != nil {
				return false, err
			}
			applied = true
			continue
		}
		if sameRow(t, local, d.data) {
			if holdsMore(t, local, d.data) {
				// Stays queued, no older than the version it completes: the cloud copy lacks a column we have.
				if _, err := tx.ExecContext(ctx, `UPDATE cloudsync_outbox SET changed_at = MAX(changed_at, ?) WHERE tbl = ? AND pk = ?`, d.changedAt, d.table, d.pk); err != nil {
					return false, err
				}
				continue
			}
			if _, err := tx.ExecContext(ctx, `DELETE FROM cloudsync_outbox WHERE tbl = ? AND pk = ? AND changed_at = ?`, d.table, d.pk, pending.Int64); err != nil {
				return false, err
			}
			continue
		}
		// Both sides changed the row. The newer edit stays live; the other
		// version is kept as a conflict for the owner to look at.
		remoteWins := d.changedAt > pending.Int64 || (d.changedAt == pending.Int64 && d.device > myDevice)
		quiet := t.name == conflictsTable || (fresh && pending.Int64 == 0)
		c := conflictRec{t: t, pk: d.pk}
		if remoteWins {
			if _, err := tx.ExecContext(ctx, `DELETE FROM cloudsync_outbox WHERE tbl = ? AND pk = ?`, d.table, d.pk); err != nil {
				return false, err
			}
			if err := applyRemote(ctx, tx, t, d, local); err != nil {
				return false, err
			}
			applied = true
			c.winDev, c.winChanged, c.winData = d.deviceName, d.changedAt, d.data
			c.loseDev, c.loseChanged, c.loseData = e.cfg.DeviceName, pending.Int64, local
		} else {
			c.winDev, c.winChanged, c.winData = e.cfg.DeviceName, pending.Int64, local
			c.loseDev, c.loseChanged, c.loseData = d.deviceName, d.changedAt, d.data
		}
		if !quiet {
			conflicts = append(conflicts, c)
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE cloudsync_state SET applying = 0 WHERE id = 1`); err != nil {
		return false, err
	}
	// Written with capture on, so the conflict reaches every instance.
	for _, c := range conflicts {
		if err := insertConflict(ctx, tx, c); err != nil {
			return false, err
		}
	}
	last := docs[len(docs)-1]
	if _, err := tx.ExecContext(ctx, `UPDATE cloudsync_state SET cursor_time = ?, cursor_name = ? WHERE id = 1`, last.serverTime, last.name); err != nil {
		return false, err
	}
	return applied || len(conflicts) > 0, tx.Commit()
}

func apply(ctx context.Context, tx *sql.Tx, t table, d remoteDoc) error {
	if d.data == nil {
		return deleteRow(ctx, tx, t, d.pk)
	}
	r := Row{}
	for k, v := range d.data {
		r[k] = v
	}
	return writeRow(ctx, tx, t, r)
}

func insertConflict(ctx context.Context, tx *sql.Tx, c conflictRec) error {
	win, err := encodeJSON(c.winData)
	if err != nil {
		return err
	}
	lose, err := encodeJSON(c.loseData)
	if err != nil {
		return err
	}
	_, err = tx.ExecContext(ctx, `INSERT INTO `+conflictsTable+` (uuid, tbl, pk, created_at, winner_device, winner_changed, winner_data, loser_device, loser_changed, loser_data)
		VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		uuid.NewString(), c.t.name, c.pk, time.Now().UnixMilli(), c.winDev, c.winChanged, win, c.loseDev, c.loseChanged, lose)
	return err
}

type outboxEntry struct {
	tbl       string
	pk        string
	changedAt int64
}

// push sends queued rows. It returns retry=true when some rows were refused
// because another instance wrote them first.
func (e *Engine) push(ctx context.Context, token string, id identity) (bool, error) {
	rows, err := e.db.QueryContext(ctx, `SELECT tbl, pk, changed_at FROM cloudsync_outbox ORDER BY changed_at, tbl, pk`)
	if err != nil {
		return false, err
	}
	var queue []outboxEntry
	for rows.Next() {
		var o outboxEntry
		if err := rows.Scan(&o.tbl, &o.pk, &o.changedAt); err != nil {
			rows.Close()
			return false, err
		}
		queue = append(queue, o)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return false, err
	}
	retry := false
	var oversize []string
	var batch []pushItem
	var entries []outboxEntry
	flush := func() error {
		if len(batch) == 0 {
			return nil
		}
		r, err := e.send(ctx, token, id, batch, entries)
		retry = retry || r
		batch, entries = nil, nil
		return err
	}
	for _, o := range queue {
		t, ok := tableByName(o.tbl)
		if !ok {
			if _, err := e.db.ExecContext(ctx, `DELETE FROM cloudsync_outbox WHERE tbl = ? AND pk = ?`, o.tbl, o.pk); err != nil {
				return false, err
			}
			continue
		}
		data, err := readRow(ctx, e.db, t, o.pk)
		if err != nil {
			return false, err
		}
		if js, _ := encodeJSON(data); len(js) > maxRow {
			oversize = append(oversize, o.tbl+"/"+o.pk)
			continue
		}
		var seen string
		err = e.db.QueryRowContext(ctx, `SELECT update_time FROM cloudsync_seen WHERE tbl = ? AND pk = ?`, o.tbl, o.pk).Scan(&seen)
		if err != nil && err != sql.ErrNoRows {
			return false, err
		}
		changed := o.changedAt
		if changed == 0 {
			changed = 1 // initial upload: older than any real edit
		}
		batch = append(batch, pushItem{table: o.tbl, pk: o.pk, data: data, changedAt: changed, lastSeen: seen})
		entries = append(entries, o)
		if len(batch) == pushChunk {
			if err := flush(); err != nil {
				return false, err
			}
		}
	}
	if err := flush(); err != nil {
		return false, err
	}
	e.stMu.Lock()
	e.oversize = oversize
	e.stMu.Unlock()
	return retry, nil
}

// send commits a batch; if one row is refused the batch is split so the rest
// still goes out.
func (e *Engine) send(ctx context.Context, token string, id identity, batch []pushItem, entries []outboxEntry) (bool, error) {
	times, err := e.fs.commit(ctx, token, id.UID, id.DeviceID, e.cfg.DeviceName, batch)
	if errors.Is(err, errPrecondition) {
		if len(batch) == 1 {
			return true, nil
		}
		retry := false
		for i := range batch {
			r, err := e.send(ctx, token, id, batch[i:i+1], entries[i:i+1])
			if err != nil {
				return false, err
			}
			retry = retry || r
		}
		return retry, nil
	}
	if err != nil {
		return false, err
	}
	tx, err := e.db.BeginTx(ctx, nil)
	if err != nil {
		return false, err
	}
	defer tx.Rollback()
	for i, o := range entries {
		// Only the version that was sent is cleared; an edit made meanwhile stays queued.
		if _, err := tx.ExecContext(ctx, `DELETE FROM cloudsync_outbox WHERE tbl = ? AND pk = ? AND changed_at = ?`, o.tbl, o.pk, o.changedAt); err != nil {
			return false, err
		}
		if _, err := tx.ExecContext(ctx, `INSERT OR REPLACE INTO cloudsync_seen (tbl, pk, update_time, hash) VALUES (?, ?, ?, ?)`,
			o.tbl, o.pk, times[i], rowHash(batch[i].data)); err != nil {
			return false, err
		}
	}
	return false, tx.Commit()
}
