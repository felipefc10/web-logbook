package models_test

import (
	"database/sql"
	"path/filepath"
	"testing"
	"time"

	"github.com/vsimakhin/web-logbook/internal/driver"
	"github.com/vsimakhin/web-logbook/internal/models"
)

// newDistanceDB is a logbook with one complete flight, LPVL-LPPR, that has no distance yet.
func newDistanceDB(t *testing.T) (*sql.DB, *models.DBModel) {
	t.Helper()
	db, err := driver.OpenDB("sqlite", filepath.Join(t.TempDir(), "web-logbook.sql"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	for _, q := range []string{
		`INSERT INTO airports (icao, iata, name, city, country, elevation, lat, lon) VALUES
			('LPVL', '', 'Maia', '', 'PT', 0, 41.278, -8.518), ('LPPR', '', 'Porto', '', 'PT', 0, 41.248, -8.681)`,
		`INSERT INTO logbook (uuid, date, departure_place, arrival_place) VALUES ('good', '2026-12-01', 'LPVL', 'LPPR')`,
	} {
		if _, err := db.Exec(q); err != nil {
			t.Fatal(err)
		}
	}
	return db, &models.DBModel{DB: db}
}

// A row that cannot be scanned ends the update early. The transaction has already written the row
// before it, so unless it is rolled back it keeps SQLite's write lock until the app is restarted.
func TestUpdateFlightRecordsDistanceReleasesTxOnScanError(t *testing.T) {
	db, m := newDistanceDB(t)
	// SQLite allows NULL in a TEXT primary key; it cannot be scanned into a string
	if _, err := db.Exec(`INSERT INTO logbook (uuid, date, departure_place, arrival_place)
		VALUES (NULL, '2026-12-02', 'LPVL', 'LPPR')`); err != nil {
		t.Fatal(err)
	}

	m.UpdateFlightRecordsDistance()

	if n := db.Stats().InUse; n != 0 {
		t.Errorf("%d connections still in use, want 0", n)
	}
	if _, err := db.Exec(`UPDATE logbook SET remarks = 'x' WHERE uuid = 'good'`); err != nil {
		t.Errorf("write after the update: %v", err)
	}
}

// A flight without a departure or arrival place has no distance to work out. It must not stop the others.
func TestUpdateFlightRecordsDistanceSkipsNullPlaces(t *testing.T) {
	db, m := newDistanceDB(t)
	if _, err := db.Exec(`INSERT INTO logbook (uuid, date, departure_place, arrival_place) VALUES
		('no-dep', '2026-12-02', NULL, 'LPPR'), ('no-arr', '2026-12-03', 'LPVL', NULL), ('neither', '2026-12-04', NULL, NULL)`); err != nil {
		t.Fatal(err)
	}

	m.UpdateFlightRecordsDistance()

	var d sql.NullFloat64
	if err := db.QueryRow(`SELECT distance FROM logbook WHERE uuid = 'good'`).Scan(&d); err != nil {
		t.Fatal(err)
	}
	if d.Float64 < 5 || d.Float64 > 10 { // about 7.6 NM
		t.Errorf("LPVL-LPPR distance = %+v, want about 7.6", d)
	}
	var n int
	if err := db.QueryRow(`SELECT COUNT(*) FROM logbook WHERE uuid <> 'good' AND distance IS NOT NULL`).Scan(&n); err != nil {
		t.Fatal(err)
	}
	if n != 0 {
		t.Errorf("%d flights without a place were given a distance, want 0", n)
	}
}

// The cache reads the airports of every route. If it did that with its first read still open, a write
// queued between the two reads (a sync right after the start) would block both until SQLite gives up.
func TestCreateDistanceCacheReadsOneAtATime(t *testing.T) {
	db, m := newDistanceDB(t)
	db.SetMaxOpenConns(1) // a second read while the first is open cannot start

	done := make(chan struct{})
	go func() {
		m.CreateDistanceCache()
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(10 * time.Second):
		t.Fatal("the cache still holds its first read open while it reads the airports")
	}
}
