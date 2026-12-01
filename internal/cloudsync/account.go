package cloudsync

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"
)

// Status is what the UI shows in its sync chip and sync page.
type Status struct {
	SignedIn   bool        `json:"signed_in"`
	Email      string      `json:"email"`
	DeviceName string      `json:"device_name"`
	Pending    int         `json:"pending"`
	Conflicts  int         `json:"conflicts"`
	LastSync   int64       `json:"last_sync"` // Unix ms of the last complete sync, 0 = never
	LastError  string      `json:"last_error"`
	Syncing    bool        `json:"syncing"`
	Oversize   []string    `json:"oversize"`    // rows too big for the cloud, kept only locally
	DeviceSign *DeviceCode `json:"device_sign"` // code to enter while a device sign-in waits
	CanDevice  bool        `json:"can_device_sign_in"`
	Applied    int64       `json:"applied"` // grows when cloud changes reach this database
}

func (e *Engine) Status(ctx context.Context) (Status, error) {
	id := e.identity()
	s := Status{SignedIn: id.UID != "", Email: id.Email, DeviceName: e.cfg.DeviceName,
		CanDevice: e.cfg.GoogleClientID != "" && e.cfg.GoogleClientSecret != ""}
	if err := e.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM cloudsync_outbox`).Scan(&s.Pending); err != nil {
		return s, err
	}
	if err := e.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM `+conflictsTable).Scan(&s.Conflicts); err != nil {
		return s, err
	}
	if err := e.db.QueryRowContext(ctx, `SELECT last_ok FROM cloudsync_state WHERE id = 1`).Scan(&s.LastSync); err != nil {
		return s, err
	}
	e.stMu.Lock()
	s.LastError, s.Syncing, s.Oversize, s.DeviceSign, s.Applied = e.lastErr, e.syncing, e.oversize, e.signingIn, e.applied
	e.stMu.Unlock()
	return s, nil
}

// SignInWithGoogle signs in with a Google ID token from the phone's account picker.
func (e *Engine) SignInWithGoogle(ctx context.Context, googleIDToken string) error {
	id, err := e.auth.signInWithGoogle(ctx, googleIDToken)
	if err != nil {
		return err
	}
	if err := e.setAccount(ctx, id); err != nil {
		return err
	}
	e.Kick()
	return nil
}

// StartDeviceSignIn begins Google's sign-in for browserless devices. The
// returned code is entered at the verification address on any other device;
// the engine finishes the sign-in in the background.
func (e *Engine) StartDeviceSignIn(ctx context.Context) (DeviceCode, error) {
	if e.cfg.GoogleClientID == "" || e.cfg.GoogleClientSecret == "" {
		return DeviceCode{}, errors.New("cloudsync: device sign-in is not configured")
	}
	dc, err := e.device.start(ctx)
	if err != nil {
		return DeviceCode{}, err
	}
	e.stMu.Lock()
	e.signingIn = &dc
	e.stMu.Unlock()
	go func() {
		bg, cancel := context.WithTimeout(context.Background(), time.Duration(dc.ExpiresIn+30)*time.Second)
		defer cancel()
		err := func() error {
			tok, err := e.device.wait(bg, dc)
			if err != nil {
				return err
			}
			return e.SignInWithGoogle(bg, tok)
		}()
		e.stMu.Lock()
		if e.signingIn == &dc {
			e.signingIn = nil
		}
		if err != nil {
			e.lastErr = "sign-in: " + err.Error()
		}
		e.stMu.Unlock()
	}()
	return dc, nil
}

// SignOut forgets the account. Queued changes stay queued and go out after the
// next sign-in.
func (e *Engine) SignOut(ctx context.Context) error {
	return e.setAccount(ctx, identity{})
}

func (e *Engine) setAccount(ctx context.Context, acc identity) error {
	e.run.Lock() // never switch accounts in the middle of a sync
	defer e.run.Unlock()
	e.idMu.Lock()
	prev := e.id
	next := prev
	next.UID, next.Email, next.RefreshToken = acc.UID, acc.Email, acc.RefreshToken
	if err := saveIdentity(e.idPath, next); err != nil {
		e.idMu.Unlock()
		return err
	}
	e.id = next
	e.idMu.Unlock()
	e.auth.set(acc.RefreshToken)
	if prev.UID == acc.UID {
		return nil
	}
	// A different account starts from scratch: join again, pull everything.
	tx, err := e.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, q := range []string{
		`UPDATE cloudsync_state SET joined = 0, join_mode = '', cursor_time = '', cursor_name = '' WHERE id = 1`,
		`DELETE FROM cloudsync_seen`,
	} {
		if _, err := tx.ExecContext(ctx, q); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// Conflict is a row that was changed on two instances before they synced.
type Conflict struct {
	UUID          string `json:"uuid"`
	Table         string `json:"table"`
	Key           string `json:"key"`
	CreatedAt     int64  `json:"created_at"`
	WinnerDevice  string `json:"winner_device"`
	WinnerChanged int64  `json:"winner_changed"`
	Winner        Row    `json:"winner"` // live now; nil = deleted
	LoserDevice   string `json:"loser_device"`
	LoserChanged  int64  `json:"loser_changed"`
	Loser         Row    `json:"loser"`
}

func (e *Engine) Conflicts(ctx context.Context) ([]Conflict, error) {
	rows, err := e.db.QueryContext(ctx, `SELECT uuid, tbl, pk, created_at, winner_device, winner_changed, IFNULL(winner_data, ''),
		loser_device, loser_changed, IFNULL(loser_data, '') FROM `+conflictsTable+` ORDER BY created_at`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	list := []Conflict{}
	for rows.Next() {
		var c Conflict
		var win, lose string
		if err := rows.Scan(&c.UUID, &c.Table, &c.Key, &c.CreatedAt, &c.WinnerDevice, &c.WinnerChanged, &win,
			&c.LoserDevice, &c.LoserChanged, &lose); err != nil {
			return nil, err
		}
		if c.Winner, err = decodeJSON(win); err != nil {
			return nil, err
		}
		if c.Loser, err = decodeJSON(lose); err != nil {
			return nil, err
		}
		list = append(list, c)
	}
	return list, rows.Err()
}

// Resolve keeps one version ("winner" or "loser") everywhere and clears the conflict.
func (e *Engine) Resolve(ctx context.Context, conflictUUID, keep string) error {
	if keep != "winner" && keep != "loser" {
		return fmt.Errorf("cloudsync: keep must be winner or loser")
	}
	tx, err := e.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var tbl, pk, data string
	err = tx.QueryRowContext(ctx, `SELECT tbl, pk, IFNULL(`+keep+`_data, '') FROM `+conflictsTable+` WHERE uuid = ?`, conflictUUID).Scan(&tbl, &pk, &data)
	if err == sql.ErrNoRows {
		return fmt.Errorf("cloudsync: conflict %s not found", conflictUUID)
	}
	if err != nil {
		return err
	}
	t, ok := tableByName(tbl)
	if !ok {
		return fmt.Errorf("cloudsync: unknown table %s", tbl)
	}
	r, err := decodeJSON(data)
	if err != nil {
		return err
	}
	// Written as a normal local edit, so it is newer than both versions and
	// goes to every instance.
	if r == nil {
		err = deleteRow(ctx, tx, t, pk)
	} else {
		err = writeRow(ctx, tx, t, r)
	}
	if err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `INSERT OR REPLACE INTO cloudsync_outbox (tbl, pk, changed_at) VALUES (?, ?, ?)`, tbl, pk, time.Now().UnixMilli()); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM `+conflictsTable+` WHERE uuid = ?`, conflictUUID); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	if e.onApplied != nil {
		e.onApplied()
	}
	e.Kick()
	return nil
}
