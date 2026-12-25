// Package cloudsync keeps several web-logbook instances (a phone and a server)
// in step through Firestore while each keeps working offline on its own SQLite
// file. Local changes are captured by SQLite triggers into an outbox, so the
// upstream model code is not touched; the outbox entry is removed only after
// Firestore confirms the write, so a crash or a lost connection can never drop
// a change.
package cloudsync

import (
	"context"
	"database/sql"
	"fmt"
	"strings"
)

// table is one synced table and its primary key column.
type table struct {
	name string
	pk   string
}

// conflictsTable holds both versions of a row edited on two instances before
// they synced. It is synced itself, so every instance shows the conflict until
// the owner resolves it on any of them.
const conflictsTable = "cloudsync_conflicts"

// syncedTables lists every table that is copied between instances. The airport
// database, auth tokens, API keys and schema metadata stay local: each instance
// downloads its own airports and keeps its own login and keys.
var syncedTables = []table{
	{"logbook", "uuid"},
	{"airports_custom", "name"},
	{"settings2", "id"},
	{"licensing", "uuid"},
	{"attachments", "uuid"},
	{"aircrafts", "reg_name"},
	{"aircraft_categories", "model"},
	{"currency", "uuid"},
	{"custom_fields", "uuid"},
	{"persons", "uuid"},
	{"person_to_log", "uuid"},
	{conflictsTable, "uuid"},
}

func tableByName(name string) (table, bool) {
	for _, t := range syncedTables {
		if t.name == name {
			return t, true
		}
	}
	return table{}, false
}

// nowMillis is the SQLite expression for the current Unix time in milliseconds.
const nowMillis = `CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)`

var ownTables = []string{
	`CREATE TABLE IF NOT EXISTS cloudsync_state (
		id INTEGER PRIMARY KEY CHECK (id = 1),
		applying INTEGER NOT NULL DEFAULT 0,
		joined INTEGER NOT NULL DEFAULT 0,
		join_mode TEXT NOT NULL DEFAULT '',
		cursor_time TEXT NOT NULL DEFAULT '',
		cursor_name TEXT NOT NULL DEFAULT '',
		last_ok INTEGER NOT NULL DEFAULT 0
	)`,
	`INSERT OR IGNORE INTO cloudsync_state (id) VALUES (1)`,
	`CREATE TABLE IF NOT EXISTS cloudsync_outbox (
		tbl TEXT NOT NULL,
		pk TEXT NOT NULL,
		changed_at INTEGER NOT NULL,
		PRIMARY KEY (tbl, pk)
	)`,
	`CREATE TABLE IF NOT EXISTS cloudsync_seen (
		tbl TEXT NOT NULL,
		pk TEXT NOT NULL,
		update_time TEXT NOT NULL,
		hash TEXT NOT NULL DEFAULT '',
		PRIMARY KEY (tbl, pk)
	)`,
	`CREATE TABLE IF NOT EXISTS ` + conflictsTable + ` (
		uuid TEXT PRIMARY KEY,
		tbl TEXT NOT NULL,
		pk TEXT NOT NULL,
		created_at INTEGER NOT NULL,
		winner_device TEXT NOT NULL,
		winner_changed INTEGER NOT NULL,
		winner_data TEXT,
		loser_device TEXT NOT NULL,
		loser_changed INTEGER NOT NULL,
		loser_data TEXT
	)`,
	newColumnsTable,
}

// install creates the sync tables and the change-capture triggers. It is safe
// to run at every start: triggers are rebuilt so new upstream columns are
// compared too.
func install(ctx context.Context, db *sql.DB) error {
	for _, q := range ownTables {
		if _, err := db.ExecContext(ctx, q); err != nil {
			return fmt.Errorf("cloudsync: create tables: %w", err)
		}
	}
	for _, t := range syncedTables {
		cols, err := columns(ctx, db, t.name)
		if err != nil {
			return err
		}
		if err := noteNewColumns(ctx, db, t, cols); err != nil {
			return err
		}
		for _, q := range triggerSQL(t, cols) {
			if _, err := db.ExecContext(ctx, q); err != nil {
				return fmt.Errorf("cloudsync: trigger on %s: %w", t.name, err)
			}
		}
	}
	return nil
}

func triggerSQL(t table, cols []string) []string {
	when := `(SELECT applying FROM cloudsync_state WHERE id = 1) = 0`
	enqueue := func(ref string) string {
		// An upsert, not INSERT OR REPLACE: the conflict clause of the statement
		// that fired the trigger would override OR REPLACE here.
		return fmt.Sprintf(`INSERT INTO cloudsync_outbox (tbl, pk, changed_at) VALUES ('%s', CAST(%s.%s AS TEXT), %s) ON CONFLICT (tbl, pk) DO UPDATE SET changed_at = excluded.changed_at;`,
			t.name, ref, t.pk, nowMillis)
	}
	// An UPDATE that changes nothing (upstream rewrites settings at every
	// start) must not create work or false conflicts.
	var changed []string
	for _, c := range cols {
		changed = append(changed, changedExpr(c))
	}
	name := "cloudsync_" + t.name
	return []string{
		fmt.Sprintf(`DROP TRIGGER IF EXISTS %s_ai`, name),
		fmt.Sprintf(`DROP TRIGGER IF EXISTS %s_au`, name),
		fmt.Sprintf(`DROP TRIGGER IF EXISTS %s_ad`, name),
		fmt.Sprintf(`CREATE TRIGGER %s_ai AFTER INSERT ON %s WHEN %s BEGIN %s END`, name, t.name, when, enqueue("NEW")),
		fmt.Sprintf(`CREATE TRIGGER %s_au AFTER UPDATE ON %s WHEN %s AND (%s) BEGIN %s %s END`,
			name, t.name, when, strings.Join(changed, " OR "), enqueue("OLD"), enqueue("NEW")),
		fmt.Sprintf(`CREATE TRIGGER %s_ad AFTER DELETE ON %s WHEN %s BEGIN %s END`, name, t.name, when, enqueue("OLD")),
	}
}

// changedExpr is the update trigger's test that a column changed.
func changedExpr(col string) string { return fmt.Sprintf("OLD.%q IS NOT NEW.%q", col, col) }

// columns returns the column names of a table as this instance's schema has them.
func columns(ctx context.Context, q queryer, name string) ([]string, error) {
	rows, err := q.QueryContext(ctx, fmt.Sprintf(`SELECT name FROM pragma_table_info('%s')`, name))
	if err != nil {
		return nil, fmt.Errorf("cloudsync: columns of %s: %w", name, err)
	}
	defer rows.Close()
	var cols []string
	for rows.Next() {
		var c string
		if err := rows.Scan(&c); err != nil {
			return nil, err
		}
		cols = append(cols, c)
	}
	if len(cols) == 0 {
		return nil, fmt.Errorf("cloudsync: table %s not found", name)
	}
	return cols, rows.Err()
}

type queryer interface {
	QueryContext(ctx context.Context, query string, args ...any) (*sql.Rows, error)
}
