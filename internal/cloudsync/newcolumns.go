package cloudsync

import (
	"context"
	"database/sql"
	"fmt"
	"strings"
)

// Instances are updated one at a time, so for a while one can have a column the
// other lacks (currency.aircraft_types, upstream 5.1.0). The older one drops the
// column from the rows it pulls and leaves it out of the rows it pushes. Two
// rules keep the value from being lost:
//   - an instance that gains a column fills it from the cloud before it pushes
//     anything (noteNewColumns, fillNewColumns)
//   - an instance that holds a value the cloud copy lacks sends the row again
//     (holdsMore, applyRemote)

const newColumnsTable = `CREATE TABLE IF NOT EXISTS cloudsync_new_columns (
		tbl TEXT NOT NULL,
		col TEXT NOT NULL,
		PRIMARY KEY (tbl, col)
	)`

// noteNewColumns records the columns a table gained since the last start: those
// its update trigger does not compare yet. It runs before the triggers are
// rebuilt, so a crash in between only means the columns are noted again. Without
// a trigger there was no sync before, and the first round reads everything.
func noteNewColumns(ctx context.Context, db *sql.DB, t table, cols []string) error {
	var trigger string
	err := db.QueryRowContext(ctx, `SELECT sql FROM sqlite_master WHERE type = 'trigger' AND name = ?`, "cloudsync_"+t.name+"_au").Scan(&trigger)
	if err == sql.ErrNoRows {
		return nil
	}
	if err != nil {
		return fmt.Errorf("cloudsync: trigger of %s: %w", t.name, err)
	}
	for _, c := range cols {
		if strings.Contains(trigger, changedExpr(c)) {
			continue
		}
		if _, err := db.ExecContext(ctx, `INSERT OR IGNORE INTO cloudsync_new_columns (tbl, col) VALUES (?, ?)`, t.name, c); err != nil {
			return fmt.Errorf("cloudsync: new column %s.%s: %w", t.name, c, err)
		}
	}
	return nil
}

// fillNewColumns reads the whole cloud copy once after an update that added
// columns, because the rows were already pulled without them. Only columns that
// are still empty here are filled, so an edit made since the update stays.
func (e *Engine) fillNewColumns(ctx context.Context, token string, id identity) error {
	added := map[string][]string{}
	rows, err := e.db.QueryContext(ctx, `SELECT tbl, col FROM cloudsync_new_columns`)
	if err != nil {
		return err
	}
	for rows.Next() {
		var tbl, col string
		if err := rows.Scan(&tbl, &col); err != nil {
			rows.Close()
			return err
		}
		added[tbl] = append(added[tbl], col)
	}
	rows.Close()
	if err := rows.Err(); err != nil || len(added) == 0 {
		return err
	}

	filled := false
	var curTime, curName string
	for {
		docs, err := e.fs.changesAfter(ctx, token, id.UID, curTime, curName, pageSize)
		if err != nil {
			return err
		}
		f, err := e.fillPage(ctx, docs, added)
		if err != nil {
			return err
		}
		filled = filled || f
		if len(docs) < pageSize {
			break
		}
		last := docs[len(docs)-1]
		curTime, curName = last.serverTime, last.name
	}
	if _, err := e.db.ExecContext(ctx, `DELETE FROM cloudsync_new_columns`); err != nil {
		return err
	}
	if filled {
		e.noteApplied()
	}
	return nil
}

func (e *Engine) fillPage(ctx context.Context, docs []remoteDoc, added map[string][]string) (bool, error) {
	tx, err := e.db.BeginTx(ctx, nil)
	if err != nil {
		return false, err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `UPDATE cloudsync_state SET applying = 1 WHERE id = 1`); err != nil {
		return false, err
	}
	filled := false
	for _, d := range docs {
		t, ok := tableByName(d.table)
		if !ok || len(added[d.table]) == 0 || d.data == nil {
			continue
		}
		local, err := readRow(ctx, tx, t, d.pk)
		if err != nil {
			return false, err
		}
		if local == nil {
			continue
		}
		for _, c := range added[d.table] {
			if isEmpty(d.data[c]) || !isEmpty(local[c]) {
				continue
			}
			if _, err := tx.ExecContext(ctx, fmt.Sprintf(`UPDATE %s SET %q = ? WHERE %s = ?`, t.name, c, t.pk), d.data[c], d.pk); err != nil {
				return false, fmt.Errorf("cloudsync: fill %s.%s: %w", t.name, c, err)
			}
			filled = true
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE cloudsync_state SET applying = 0 WHERE id = 1`); err != nil {
		return false, err
	}
	return filled, tx.Commit()
}

// holdsMore reports whether our row has a value in a column the cloud copy lacks
// altogether: an older instance wrote it.
func holdsMore(local, remote Row) bool {
	if local == nil || remote == nil {
		return false
	}
	for k, v := range local {
		if _, ok := remote[k]; !ok && !isEmpty(v) {
			return true
		}
	}
	return false
}

// applyRemote takes over the remote version of our row. If an older instance wrote
// it, the row is sent again, completed with the columns the cloud copy lost. It
// keeps the time of the edit it completes, so it never beats a newer one.
func applyRemote(ctx context.Context, tx *sql.Tx, t table, d remoteDoc, local Row) error {
	if err := apply(ctx, tx, t, d); err != nil || !holdsMore(local, d.data) {
		return err
	}
	_, err := tx.ExecContext(ctx, `INSERT INTO cloudsync_outbox (tbl, pk, changed_at) VALUES (?, ?, ?)`, d.table, d.pk, d.changedAt)
	return err
}

// isEmpty: NULL, an empty text or 0, what a column holds before anything is entered.
func isEmpty(v any) bool {
	v = normalize(v)
	return v == nil || v == "" || v == int64(0) || v == float64(0)
}
