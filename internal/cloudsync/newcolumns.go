package cloudsync

import (
	"context"
	"database/sql"
	"fmt"
	"maps"
)

// newerColumns lists the columns that an instance on an earlier version may not
// have yet. An update that adds a column to a synced table adds it here
// (TestSyncedColumnsAreKnown reminds of it).
//
// Instances are updated one at a time, and the older one drops the column from
// the rows it pulls and leaves it out of the rows it pushes. Two rules keep the
// value from being lost:
//   - an instance that gains the column fills it from the cloud before it pushes
//     anything (noteNewColumns, fillNewColumns)
//   - an instance that holds a value the cloud copy lacks sends the row again
//     (holdsMore)
var newerColumns = map[string][]string{
	"currency": {"aircraft_types"}, // upstream 5.1.0
}

const newColumnsTable = `CREATE TABLE IF NOT EXISTS cloudsync_new_columns (
		tbl TEXT NOT NULL,
		col TEXT NOT NULL,
		PRIMARY KEY (tbl, col)
	)`

// noteNewColumns records the columns a table gained since the last start: those
// its update trigger does not compare yet. It runs before the triggers are
// rebuilt, so a crash in between only means the columns are noted again. Without
// a trigger there was no sync before, and the first round reads everything.
func noteNewColumns(ctx context.Context, db *sql.DB, t table) error {
	for _, c := range newerColumns[t.name] {
		if _, err := db.ExecContext(ctx, `INSERT OR IGNORE INTO cloudsync_new_columns (tbl, col)
			SELECT tbl_name, ? FROM sqlite_master WHERE type = 'trigger' AND name = ? AND instr(sql, ?) = 0`,
			c, "cloudsync_"+t.name+"_au", changedExpr(c)); err != nil {
			return fmt.Errorf("cloudsync: new column %s.%s: %w", t.name, c, err)
		}
	}
	return nil
}

// fillNewColumns reads the rows of a table that gained a column from the cloud
// once more, because they were already pulled without it. Only rows where the
// column is still empty are filled, so an edit made since the update stays.
func (e *Engine) fillNewColumns(ctx context.Context, token string, id identity) error {
	for name, cols := range newerColumns {
		t, _ := tableByName(name)
		for _, c := range cols {
			var noted bool
			if err := e.db.QueryRowContext(ctx, `SELECT EXISTS (SELECT 1 FROM cloudsync_new_columns WHERE tbl = ? AND col = ?)`, name, c).Scan(&noted); err != nil {
				return err
			}
			if !noted {
				continue
			}
			if err := e.fillNewColumn(ctx, token, id, t, c); err != nil {
				return fmt.Errorf("cloudsync: fill %s.%s: %w", name, c, err)
			}
		}
	}
	return nil
}

func (e *Engine) fillNewColumn(ctx context.Context, token string, id identity, t table, col string) error {
	pks, err := e.primaryKeys(ctx, t)
	if err != nil {
		return err
	}
	docs, err := e.fs.get(ctx, token, id.UID, t.name, pks)
	if err != nil {
		return err
	}
	tx, err := e.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `UPDATE cloudsync_state SET applying = 1 WHERE id = 1`); err != nil {
		return err
	}
	filled := false
	for _, d := range docs {
		local, err := readRow(ctx, tx, t, d.pk)
		if err != nil {
			return err
		}
		if local == nil || !isEmpty(local[col]) || isEmpty(d.data[col]) {
			continue
		}
		if _, err := tx.ExecContext(ctx, fmt.Sprintf(`UPDATE %s SET %q = ? WHERE %s = ?`, t.name, col, t.pk), d.data[col], d.pk); err != nil {
			return err
		}
		filled = true
	}
	if _, err := tx.ExecContext(ctx, `UPDATE cloudsync_state SET applying = 0 WHERE id = 1`); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM cloudsync_new_columns WHERE tbl = ? AND col = ?`, t.name, col); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	if filled {
		e.noteApplied()
	}
	return nil
}

func (e *Engine) primaryKeys(ctx context.Context, t table) ([]string, error) {
	rows, err := e.db.QueryContext(ctx, fmt.Sprintf(`SELECT CAST(%s AS TEXT) FROM %s`, t.pk, t.name))
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var pks []string
	for rows.Next() {
		var pk string
		if err := rows.Scan(&pk); err != nil {
			return nil, err
		}
		pks = append(pks, pk)
	}
	return pks, rows.Err()
}

// holdsMore reports whether our row has a value in a newer column that the
// remote version lacks altogether: an older instance wrote it.
func holdsMore(t table, local, remote Row) bool {
	if local == nil || remote == nil {
		return false
	}
	for _, c := range newerColumns[t.name] {
		if _, ok := remote[c]; !ok && !isEmpty(local[c]) {
			return true
		}
	}
	return false
}

// withoutNewer is the row as an older instance would write it.
func withoutNewer(t table, r Row) Row {
	o := maps.Clone(r)
	for _, c := range newerColumns[t.name] {
		delete(o, c)
	}
	return o
}

// unedited reports whether our row still has the content that was last synced, whose hash is base.
// A value in a column that an older instance left out is no edit either: applyRemote keeps it.
func unedited(t table, local, remote Row, base string) bool {
	if rowHash(local) == base {
		return true
	}
	return holdsMore(t, local, remote) && rowHash(withoutNewer(t, local)) == base
}

// applyRemote takes over the remote version of our row. If an older instance wrote
// it, the row is sent again, completed with the columns the cloud copy lost. It
// keeps the time of the edit it completes, so it never beats a newer one.
func applyRemote(ctx context.Context, tx *sql.Tx, t table, d remoteDoc, local Row) error {
	if err := apply(ctx, tx, t, d); err != nil {
		return err
	}
	if !holdsMore(t, local, d.data) {
		return nil
	}
	_, err := tx.ExecContext(ctx, `INSERT INTO cloudsync_outbox (tbl, pk, changed_at) VALUES (?, ?, ?)`, d.table, d.pk, d.changedAt)
	return err
}

// isEmpty: NULL, an empty text or 0, what a column holds before anything is entered.
func isEmpty(v any) bool {
	v = normalize(v)
	return v == nil || v == "" || v == int64(0) || v == float64(0)
}
