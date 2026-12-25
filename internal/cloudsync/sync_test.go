package cloudsync

// These tests run two or three instances against the Firestore emulator:
//   npx firebase-tools emulators:start --only firestore --project demo-logbook
//   FIRESTORE_EMULATOR_HOST=127.0.0.1:8085 go test ./internal/cloudsync/
// Without the emulator they are skipped.

import (
	"context"
	"database/sql"
	"encoding/json"
	"fmt"
	"math/rand"
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"strconv"
	"testing"

	"github.com/google/uuid"
	"github.com/vsimakhin/web-logbook/internal/driver"
)

type ownerToken struct{}

func (ownerToken) token(context.Context) (string, error) { return "owner", nil }

type inst struct {
	t  *testing.T
	db *sql.DB
	e  *Engine
}

func emulator(t *testing.T) string {
	host := os.Getenv("FIRESTORE_EMULATOR_HOST")
	if host == "" {
		t.Skip("FIRESTORE_EMULATOR_HOST not set")
	}
	return "http://" + host + "/v1"
}

func newInst(t *testing.T, uid, name string) *inst {
	t.Helper()
	return openInst(t, uid, name, func(*sql.DB) {})
}

// openInst lets prepare change the new database before sync starts on it.
func openInst(t *testing.T, uid, name string, prepare func(*sql.DB)) *inst {
	t.Helper()
	url := emulator(t)
	dir := t.TempDir()
	db, err := driver.OpenDB("sqlite", filepath.Join(dir, "web-logbook.sql"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	prepare(db)
	cfg := Config{ProjectID: "demo-logbook", DeviceName: name, FirestoreURL: url}
	e, err := New(context.Background(), db, filepath.Join(dir, "web-logbook.sql.sync-account.json"), cfg, t.Logf, nil)
	if err != nil {
		t.Fatal(err)
	}
	e.ts = ownerToken{}
	e.id.UID = uid
	return &inst{t: t, db: db, e: e}
}

func (i *inst) exec(q string, args ...any) {
	i.t.Helper()
	if _, err := i.db.Exec(q, args...); err != nil {
		i.t.Fatalf("%s: %v", q, err)
	}
}

func (i *inst) sync() {
	i.t.Helper()
	if err := i.e.Sync(context.Background()); err != nil {
		i.t.Fatalf("%s sync: %v", i.e.cfg.DeviceName, err)
	}
}

func (i *inst) addFlight(remarks string) string {
	id := uuid.NewString()
	i.exec(`INSERT INTO logbook (uuid, date, remarks, total_time) VALUES (?, '2026-12-01', ?, 60)`, id, remarks)
	return id
}

func (i *inst) remarks(id string) (string, bool) {
	var r string
	err := i.db.QueryRow(`SELECT remarks FROM logbook WHERE uuid = ?`, id).Scan(&r)
	if err == sql.ErrNoRows {
		return "", false
	}
	if err != nil {
		i.t.Fatal(err)
	}
	return r, true
}

func (i *inst) count(q string) int {
	var n int
	if err := i.db.QueryRow(q).Scan(&n); err != nil {
		i.t.Fatal(err)
	}
	return n
}

// dump returns every synced table as sorted JSON, for comparing instances.
func (i *inst) dump() map[string][]string {
	out := map[string][]string{}
	for _, t := range syncedTables {
		rows, err := i.db.Query(fmt.Sprintf(`SELECT CAST(%s AS TEXT) FROM %s`, t.pk, t.name))
		if err != nil {
			i.t.Fatal(err)
		}
		var pks []string
		for rows.Next() {
			var pk string
			rows.Scan(&pk)
			pks = append(pks, pk)
		}
		rows.Close()
		for _, pk := range pks {
			r, err := readRow(context.Background(), i.db, t, pk)
			if err != nil {
				i.t.Fatal(err)
			}
			if t.name == "settings2" {
				var m any
				json.Unmarshal([]byte(r["settings"].(string)), &m)
				r["settings"] = m
			}
			js, _ := json.Marshal(r)
			out[t.name] = append(out[t.name], string(js))
		}
		sort.Strings(out[t.name])
	}
	return out
}

func syncAll(insts ...*inst) {
	for round := 0; round < 3; round++ {
		for _, i := range insts {
			i.sync()
		}
	}
}

func assertSame(t *testing.T, insts ...*inst) {
	t.Helper()
	want := insts[0].dump()
	for _, i := range insts[1:] {
		got := i.dump()
		for tbl := range want {
			if !reflect.DeepEqual(want[tbl], got[tbl]) {
				t.Fatalf("table %s differs between %s and %s:\n%v\n%v", tbl, insts[0].e.cfg.DeviceName, i.e.cfg.DeviceName, want[tbl], got[tbl])
			}
		}
	}
	for _, i := range insts {
		if n := i.count(`SELECT COUNT(*) FROM cloudsync_outbox`); n != 0 {
			t.Fatalf("%s still has %d queued changes", i.e.cfg.DeviceName, n)
		}
	}
}

func TestRoundTrip(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), newInst(t, uid, "Phone")

	f := ha.addFlight("from HA")
	syncAll(ha, phone)
	if r, ok := phone.remarks(f); !ok || r != "from HA" {
		t.Fatalf("phone did not get the flight: %q %v", r, ok)
	}

	phone.exec(`UPDATE logbook SET remarks = 'edited on phone' WHERE uuid = ?`, f)
	syncAll(phone, ha)
	if r, _ := ha.remarks(f); r != "edited on phone" {
		t.Fatalf("HA did not get the edit: %q", r)
	}

	ha.exec(`DELETE FROM logbook WHERE uuid = ?`, f)
	syncAll(ha, phone)
	if _, ok := phone.remarks(f); ok {
		t.Fatal("delete did not reach the phone")
	}
	assertSame(t, ha, phone)
	if n := phone.count(`SELECT COUNT(*) FROM cloudsync_conflicts`); n != 0 {
		t.Fatalf("unexpected conflicts: %d", n)
	}
}

func TestOfflineFlightsOnBothSides(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), newInst(t, uid, "Phone")
	syncAll(ha, phone)
	var ids []string
	for n := 0; n < 20; n++ {
		ids = append(ids, ha.addFlight(fmt.Sprint("ha ", n)), phone.addFlight(fmt.Sprint("phone ", n)))
	}
	syncAll(phone, ha)
	for _, id := range ids {
		if _, ok := ha.remarks(id); !ok {
			t.Fatalf("HA lost flight %s", id)
		}
		if _, ok := phone.remarks(id); !ok {
			t.Fatalf("phone lost flight %s", id)
		}
	}
	assertSame(t, ha, phone)
}

func TestConflictIsShownEverywhereAndResolvable(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), newInst(t, uid, "Phone")
	f := ha.addFlight("original")
	syncAll(ha, phone)

	phone.exec(`UPDATE logbook SET remarks = 'phone version' WHERE uuid = ?`, f)
	ha.exec(`UPDATE logbook SET remarks = 'HA version' WHERE uuid = ?`, f)
	// Make the HA edit clearly newer.
	ha.exec(`UPDATE cloudsync_outbox SET changed_at = changed_at + 60000 WHERE pk = ?`, f)
	phone.sync() // phone's edit reaches the cloud first
	ha.sync()    // HA sees it, its own edit is newer: HA wins, conflict recorded
	syncAll(phone, ha)

	for _, i := range []*inst{ha, phone} {
		if r, _ := i.remarks(f); r != "HA version" {
			t.Fatalf("%s: live version %q, want the newer HA version", i.e.cfg.DeviceName, r)
		}
		list, err := i.e.Conflicts(context.Background())
		if err != nil {
			t.Fatal(err)
		}
		if len(list) != 1 || list[0].Loser["remarks"] != "phone version" || list[0].LoserDevice != "Phone" {
			t.Fatalf("%s: conflict not shown correctly: %+v", i.e.cfg.DeviceName, list)
		}
	}
	assertSame(t, ha, phone)

	// The owner keeps the phone version, on the phone.
	list, _ := phone.e.Conflicts(context.Background())
	if err := phone.e.Resolve(context.Background(), list[0].UUID, "loser"); err != nil {
		t.Fatal(err)
	}
	syncAll(phone, ha)
	for _, i := range []*inst{ha, phone} {
		if r, _ := i.remarks(f); r != "phone version" {
			t.Fatalf("%s: after resolve %q", i.e.cfg.DeviceName, r)
		}
		if n := i.count(`SELECT COUNT(*) FROM cloudsync_conflicts`); n != 0 {
			t.Fatalf("%s: conflict not cleared", i.e.cfg.DeviceName)
		}
	}
	assertSame(t, ha, phone)
}

func TestDeleteNeverBeatsNewerEdit(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), newInst(t, uid, "Phone")
	f := ha.addFlight("original")
	syncAll(ha, phone)
	ha.exec(`DELETE FROM logbook WHERE uuid = ?`, f)
	phone.exec(`UPDATE logbook SET remarks = 'newer edit' WHERE uuid = ?`, f)
	phone.exec(`UPDATE cloudsync_outbox SET changed_at = changed_at + 60000 WHERE pk = ?`, f)
	syncAll(ha, phone)
	for _, i := range []*inst{ha, phone} {
		if r, ok := i.remarks(f); !ok || r != "newer edit" {
			t.Fatalf("%s: the newer edit was lost (%q %v)", i.e.cfg.DeviceName, r, ok)
		}
	}
	if n := ha.count(`SELECT COUNT(*) FROM cloudsync_conflicts`); n != 1 {
		t.Fatalf("want 1 conflict, got %d", n)
	}
	assertSame(t, ha, phone)
}

func TestCrashBetweenCloudWriteAndOutboxClear(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), newInst(t, uid, "Phone")
	syncAll(ha, phone)
	f := phone.addFlight("in the air")
	// The write reaches Firestore but the process dies before the outbox is cleared.
	data, _ := readRow(context.Background(), phone.db, table{"logbook", "uuid"}, f)
	_, err := phone.e.fs.commit(context.Background(), "owner", uid, phone.e.id.DeviceID, "Phone",
		[]pushItem{{table: "logbook", pk: f, data: data, changedAt: 5}})
	if err != nil {
		t.Fatal(err)
	}
	syncAll(phone, ha)
	if _, ok := ha.remarks(f); !ok {
		t.Fatal("flight lost after the crash")
	}
	assertSame(t, ha, phone)
}

func TestSettingsSyncButLoginStaysLocal(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), newInst(t, uid, "Phone")
	ha.exec(`UPDATE settings2 SET settings = json_set(settings, '$.owner_name', 'Pilot', '$.auth_enabled', json('true'), '$.login', 'ha-user', '$.hash', 'ha-hash') WHERE id = 0`)
	phone.exec(`UPDATE settings2 SET settings = json_set(settings, '$.login', 'phone-user') WHERE id = 0`)
	syncAll(ha, phone)
	var owner, login string
	var auth any
	phone.db.QueryRow(`SELECT json_extract(settings, '$.owner_name'), json_extract(settings, '$.login'), json_extract(settings, '$.auth_enabled') FROM settings2 WHERE id = 0`).Scan(&owner, &login, &auth)
	if owner != "Pilot" || login != "phone-user" || auth == int64(1) {
		t.Fatalf("phone settings: owner %q login %q auth %v", owner, login, auth)
	}
	var hash any
	phone.db.QueryRow(`SELECT json_extract(settings, '$.hash') FROM settings2 WHERE id = 0`).Scan(&hash)
	if hash == "ha-hash" {
		t.Fatal("the password hash left Home Assistant")
	}
}

func TestFreshDeviceTakesTheCloudCopyQuietly(t *testing.T) {
	uid := uuid.NewString()
	ha := newInst(t, uid, "Home Assistant")
	for n := 0; n < 5; n++ {
		ha.addFlight(fmt.Sprint(n))
	}
	ha.exec(`UPDATE settings2 SET settings = json_set(settings, '$.owner_name', 'Pilot') WHERE id = 0`)
	syncAll(ha)
	phone := newInst(t, uid, "Phone")
	phone.exec(`UPDATE settings2 SET settings = json_set(settings, '$.owner_name', 'Default') WHERE id = 0`)
	syncAll(phone, ha)
	if n := phone.count(`SELECT COUNT(*) FROM logbook`); n != 5 {
		t.Fatalf("phone has %d flights", n)
	}
	if n := phone.count(`SELECT COUNT(*) FROM cloudsync_conflicts`); n != 0 {
		t.Fatalf("fresh device made %d conflicts", n)
	}
	assertSame(t, ha, phone)
}

func TestMergeOfTwoRealLogbooksKeepsEverything(t *testing.T) {
	uid := uuid.NewString()
	ha, phone := newInst(t, uid, "Home Assistant"), newInst(t, uid, "Phone")
	shared := uuid.NewString()
	ha.exec(`INSERT INTO logbook (uuid, date, remarks) VALUES (?, '2026-01-01', 'ha copy')`, shared)
	phone.exec(`INSERT INTO logbook (uuid, date, remarks) VALUES (?, '2026-01-01', 'phone copy')`, shared)
	a, b := ha.addFlight("only ha"), phone.addFlight("only phone")
	syncAll(ha, phone)
	for _, id := range []string{a, b, shared} {
		if _, ok := phone.remarks(id); !ok {
			t.Fatalf("flight %s missing", id)
		}
	}
	if n := phone.count(`SELECT COUNT(*) FROM cloudsync_conflicts WHERE tbl = 'logbook'`); n != 1 {
		t.Fatalf("want the differing shared flight as 1 conflict, got %d", n)
	}
	assertSame(t, ha, phone)
}

// TestSoak runs random edits on three instances with random syncs and checks
// that they end identical with no flight lost.
func TestSoak(t *testing.T) {
	runs, _ := strconv.Atoi(os.Getenv("SOAK_RUNS"))
	for seed := 1; seed <= max(runs, 1); seed++ {
		t.Run(fmt.Sprint("seed", seed), func(t *testing.T) { soak(t, int64(seed)) })
	}
}

func soak(t *testing.T, seed int64) {
	uid := uuid.NewString()
	insts := []*inst{newInst(t, uid, "Home Assistant"), newInst(t, uid, "Phone"), newInst(t, uid, "Tablet")}
	rng := rand.New(rand.NewSource(seed))
	created := map[string]bool{}
	deleted := map[string]bool{}
	var all []string
	for step := 0; step < 300; step++ {
		i := insts[rng.Intn(len(insts))]
		switch op := rng.Intn(10); {
		case op < 4:
			id := i.addFlight(fmt.Sprint("step ", step))
			created[id] = true
			all = append(all, id)
		case op < 7 && len(all) > 0:
			i.exec(`UPDATE logbook SET remarks = ? WHERE uuid = ?`, fmt.Sprint("edit ", step), all[rng.Intn(len(all))])
		case op == 8 && rng.Intn(2) == 0:
			// aircraft, including renames that change the primary key
			reg := fmt.Sprint("CS-", rng.Intn(5))
			if rng.Intn(3) == 0 {
				i.exec(`UPDATE OR IGNORE aircrafts SET reg_name = ? WHERE reg_name = ?`, fmt.Sprint("CS-", rng.Intn(5)+5), reg)
			} else {
				i.exec(`INSERT INTO aircrafts (reg_name, aircraft_model) VALUES (?, ?) ON CONFLICT DO UPDATE SET aircraft_model = excluded.aircraft_model`, reg, fmt.Sprint("C", step))
			}
		case op < 8 && len(all) > 0:
			id := all[rng.Intn(len(all))]
			i.exec(`DELETE FROM logbook WHERE uuid = ?`, id)
			deleted[id] = true
		default:
			i.sync()
		}
	}
	syncAll(insts...)
	assertSame(t, insts...)
	for id := range created {
		if deleted[id] {
			continue
		}
		if _, ok := insts[0].remarks(id); !ok {
			t.Fatalf("flight %s was never deleted but is gone", id)
		}
	}
	t.Logf("%d flights, %d conflicts", insts[0].count(`SELECT COUNT(*) FROM logbook`), insts[0].count(`SELECT COUNT(*) FROM cloudsync_conflicts`))
}
