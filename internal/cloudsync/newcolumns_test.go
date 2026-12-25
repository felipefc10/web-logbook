package cloudsync

import (
	"context"
	"database/sql"
	"path/filepath"
	"testing"

	"github.com/google/uuid"
	"github.com/vsimakhin/web-logbook/internal/driver"
)

// olderInst is an instance that has not been updated to 5.1.0 yet: its currency table has no
// aircraft_types.
func olderInst(t *testing.T, uid, name string) *inst {
	t.Helper()
	return openInst(t, uid, name, func(db *sql.DB) {
		if _, err := db.Exec(`ALTER TABLE currency DROP COLUMN aircraft_types`); err != nil {
			t.Fatal(err)
		}
	})
}

// update is the update to 5.1.0: the column appears and the engine starts again on the same files.
func (i *inst) update() {
	i.t.Helper()
	i.exec(`ALTER TABLE currency ADD COLUMN aircraft_types TEXT`)
	old := i.e
	e, err := New(context.Background(), i.db, old.idPath, old.cfg, i.t.Logf, nil)
	if err != nil {
		i.t.Fatal(err)
	}
	e.ts = ownerToken{}
	e.id.UID = old.id.UID
	i.e = e
}

func (i *inst) addRule(name string) string {
	id := uuid.NewString()
	i.exec(`INSERT INTO currency (uuid, name, metric, target_value, time_frame_unit, time_frame_value, comparison, filters)
		VALUES (?, ?, 'landings.all', 3, 'days', 90, '>=', '')`, id, name)
	return id
}

func (i *inst) wantRule(id, name, types string) {
	i.t.Helper()
	var n string
	var a sql.NullString
	if err := i.db.QueryRow(`SELECT name, aircraft_types FROM currency WHERE uuid = ?`, id).Scan(&n, &a); err != nil {
		i.t.Fatal(err)
	}
	if n != name || a.String != types {
		i.t.Fatalf("%s: rule %q for types %q, want %q for %q", i.e.cfg.DeviceName, n, a.String, name, types)
	}
}

func wantNoConflicts(t *testing.T, insts ...*inst) {
	t.Helper()
	for _, i := range insts {
		if n := i.count(`SELECT COUNT(*) FROM cloudsync_conflicts`); n != 0 {
			t.Fatalf("%s: %d conflicts", i.e.cfg.DeviceName, n)
		}
	}
}

// Home Assistant is updated first and gets the aircraft types; the phone pulls the rule without
// them, and must have them once it is updated too.
func TestNewColumnReachesAnInstanceUpdatedLater(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), olderInst(t, uid, "Phone")
	for n := 0; n < pageSize+20; n++ { // more than one page in the cloud
		ha.addFlight("made-up")
	}
	rule := ha.addRule("Passengers")
	ha.exec(`UPDATE currency SET aircraft_types = 'C172,PA28' WHERE uuid = ?`, rule)
	syncAll(ha, phone)

	phone.update()
	syncAll(phone, ha)
	phone.wantRule(rule, "Passengers", "C172,PA28")
	ha.wantRule(rule, "Passengers", "C172,PA28")
	if n := phone.count(`SELECT COUNT(*) FROM cloudsync_new_columns`); n != 0 {
		t.Fatalf("the cloud copy would be read again: %d", n)
	}

	// From here both sides sync the column like any other, clearing it included.
	phone.exec(`UPDATE currency SET aircraft_types = '' WHERE uuid = ?`, rule)
	syncAll(phone, ha)
	ha.wantRule(rule, "Passengers", "")
	assertSame(t, ha, phone)
	wantNoConflicts(t, ha, phone)
}

// An edit on the instance without the column removes it from the cloud copy; the instance that
// has it puts it back.
func TestNewColumnSurvivesAnEditOnAnOlderInstance(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), olderInst(t, uid, "Phone")
	rule := ha.addRule("Passengers")
	ha.exec(`UPDATE currency SET aircraft_types = 'C172' WHERE uuid = ?`, rule)
	syncAll(ha, phone)

	phone.exec(`UPDATE currency SET name = 'Renamed on the phone' WHERE uuid = ?`, rule)
	syncAll(phone, ha)
	ha.wantRule(rule, "Renamed on the phone", "C172")

	phone.update()
	syncAll(phone, ha)
	phone.wantRule(rule, "Renamed on the phone", "C172")
	assertSame(t, ha, phone)
	wantNoConflicts(t, ha, phone)
}

// An edit made before the update and not sent yet must not go out with the column empty.
func TestNewColumnIsFilledBeforeAWaitingEditIsSent(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), olderInst(t, uid, "Phone")
	edited, typed := ha.addRule("Edited offline"), ha.addRule("Types set offline")
	ha.exec(`UPDATE currency SET aircraft_types = 'C172'`)
	syncAll(ha, phone)

	phone.exec(`UPDATE currency SET name = 'New name' WHERE uuid = ?`, edited)
	phone.update()
	phone.exec(`UPDATE currency SET aircraft_types = 'PA34' WHERE uuid = ?`, typed) // set here since the update: stays
	syncAll(phone, ha)
	for _, i := range []*inst{ha, phone} {
		i.wantRule(edited, "New name", "C172")
		i.wantRule(typed, "Types set offline", "PA34")
	}
	assertSame(t, ha, phone)
	wantNoConflicts(t, ha, phone)
}

// The completion Home Assistant waits to send is no edit: another edit on the older phone just applies.
func TestCompletedRowIsNoConflict(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), olderInst(t, uid, "Phone")
	rule := ha.addRule("Passengers")
	ha.exec(`UPDATE currency SET aircraft_types = 'C172' WHERE uuid = ?`, rule)
	syncAll(ha, phone)

	phone.exec(`UPDATE currency SET name = 'First' WHERE uuid = ?`, rule)
	phone.sync()
	if err := ha.e.pull(context.Background(), "owner", ha.e.identity()); err != nil { // and no push: the network is gone
		t.Fatal(err)
	}
	ha.exec(`UPDATE currency SET aircraft_types = 'C172,PA28' WHERE uuid = ?`, rule) // an edit of the types alone survives too
	phone.exec(`UPDATE currency SET name = 'Second' WHERE uuid = ?`, rule)
	phone.sync()
	syncAll(ha, phone)
	ha.wantRule(rule, "Second", "C172,PA28")
	wantNoConflicts(t, ha, phone)
}

// A row completed when an instance joins keeps the time of the edit it completes.
func TestCompletedRowKeepsItsTime(t *testing.T) {
	uid := uuid.NewString()
	phone, ha := olderInst(t, uid, "Phone"), newInst(t, uid, "Home Assistant")
	phone.sync()
	rule := phone.addRule("Passengers") // after the first sync, so it goes out with its own time
	phone.sync()
	stored := func() remoteDoc {
		docs, err := phone.e.fs.get(context.Background(), "owner", uid, "currency", []string{rule, "not in the cloud"})
		if err != nil || len(docs) != 1 {
			t.Fatalf("%d documents, %v", len(docs), err)
		}
		return docs[0]
	}
	edited := stored().changedAt

	ha.addFlight("made-up") // with a flight it merges instead of taking the cloud copy
	ha.exec(`INSERT INTO currency (uuid, name, metric, target_value, time_frame_unit, time_frame_value, comparison, filters, aircraft_types)
		VALUES (?, 'Passengers', 'landings.all', 3, 'days', 90, '>=', '', 'C172')`, rule)
	ha.exec(`DELETE FROM cloudsync_outbox`)
	ha.sync()
	if d := stored(); d.data["aircraft_types"] != "C172" || d.changedAt != edited {
		t.Fatalf("types %v, edited at %d, want C172 at %d", d.data["aircraft_types"], d.changedAt, edited)
	}
}

// A column upstream dropped can still be in an old database; it must not make instances send rows back and forth.
func TestLeftoverColumnIsNotSentAgain(t *testing.T) {
	c, _ := tableByName("currency")
	if holdsMore(c, Row{"uuid": "a", "update_time": int64(1), "aircraft_types": ""}, Row{"uuid": "a"}) {
		t.Fatal("only newerColumns may complete a row")
	}
}

// installedDB is a new database with the sync tables and triggers, but no engine: it needs no emulator.
func installedDB(t *testing.T) *sql.DB {
	t.Helper()
	db, err := driver.OpenDB("sqlite", filepath.Join(t.TempDir(), "web-logbook.sql"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	if err := install(context.Background(), db); err != nil {
		t.Fatal(err)
	}
	return db
}

// Fails when an update adds a column to a synced table.
func TestSyncedColumnsAreKnown(t *testing.T) {
	db := installedDB(t)
	known := map[string]int{
		"logbook": 31, "airports_custom": 7, "settings2": 2, "licensing": 10, "attachments": 4, "aircrafts": 3,
		"aircraft_categories": 3, "currency": 11, "custom_fields": 8, "persons": 7, "person_to_log": 4, conflictsTable: 10,
	}
	for _, tbl := range syncedTables {
		cols, err := columns(context.Background(), db, tbl.name)
		if err != nil {
			t.Fatal(err)
		}
		if len(cols) != known[tbl.name] {
			t.Errorf("%s has %d columns, known are %d: add a new one to newerColumns, then update the number here", tbl.name, len(cols), known[tbl.name])
		}
	}
}

// API keys (upstream 5.1.0) open one instance's API: they are never queued, whatever happens to them.
func TestAPIKeysAreNotQueued(t *testing.T) {
	db := installedDB(t)
	for _, q := range []string{
		`DELETE FROM cloudsync_outbox`,
		`INSERT INTO api_keys (uuid, name, key_hash, key_prefix, scope, created_at) VALUES ('k', 'made-up', 'hash', 'wlb_test', 'read_only', '2026-12-25 10:00:00')`,
		`UPDATE api_keys SET last_used_at = '2026-12-25 11:00:00'`,
		`DELETE FROM api_keys`,
	} {
		if _, err := db.Exec(q); err != nil {
			t.Fatal(err)
		}
	}
	var n int
	if err := db.QueryRow(`SELECT (SELECT COUNT(*) FROM cloudsync_outbox) + (SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND tbl_name = 'api_keys')`).Scan(&n); err != nil {
		t.Fatal(err)
	}
	if _, synced := tableByName("api_keys"); synced || n != 0 {
		t.Fatalf("API keys would be sent: in the synced tables %v, %d queued or watched", synced, n)
	}
}
