package driver

import (
	"database/sql"
	"path/filepath"
	"strings"
	"testing"

	"github.com/stretchr/testify/require"
)

// oldDatabase makes a database as an earlier version left it, with made-up data: a flight to
// another aerodrome, a round trip and a currency rule.
func oldDatabase(t *testing.T, versions string, undo ...string) string {
	t.Helper()
	dsn := filepath.Join(t.TempDir(), "web-logbook.sql")
	db, err := OpenDB(SQLite, dsn)
	require.NoError(t, err)
	defer db.Close()
	steps := []string{
		`INSERT INTO logbook (uuid, date, departure_place, arrival_place, total_time) VALUES ('away', '2026-01-02', 'LPPR', 'LPPT', 60), ('local', '2026-01-03', 'LPPR', 'LPPR', 45)`,
		`INSERT INTO currency (uuid, name, metric, target_value, time_frame_unit, time_frame_value, comparison, filters) VALUES ('rule', 'Made-up rule', 'landings.all', 3, 'days', 90, '>=', 'SEP')`,
		`DROP VIEW logbook_view`,
	}
	steps = append(steps, undo...)
	steps = append(steps, `DELETE FROM metadata`)
	for _, v := range strings.Split(versions, ",") {
		steps = append(steps, `INSERT INTO metadata (version, created_at) VALUES ('`+v+`', '20261201 10:00:00')`)
	}
	for _, q := range steps {
		_, err := db.Exec(q)
		require.NoError(t, err, q)
	}
	return dsn
}

func crossCountryTimes(t *testing.T, db *sql.DB) map[string]int {
	t.Helper()
	rows, err := db.Query(`SELECT uuid, cc_time FROM logbook_view`)
	require.NoError(t, err)
	defer rows.Close()
	got := map[string]int{}
	for rows.Next() {
		var uuid string
		var xc int
		require.NoError(t, rows.Scan(&uuid, &xc))
		got[uuid] = xc
	}
	return got
}

// The fork's 106 has cc_time only, upstream's 107 has api_keys and aircraft_types only.
func TestUpgradeFromBothLines(t *testing.T) {
	const (
		noKeys  = `DROP TABLE api_keys`
		noTypes = `ALTER TABLE currency DROP COLUMN aircraft_types`
		noXC    = `ALTER TABLE logbook DROP COLUMN cc_time`
		byHand  = `UPDATE logbook SET cc_time = 40 WHERE uuid = 'local'` // entered on the round trip only
	)
	tests := []struct {
		name     string
		versions string // as the metadata table has them
		undo     []string
		want     map[string]int
	}{
		{"5.0.2", "105", []string{noKeys, noTypes, noXC}, map[string]int{"away": 60, "local": 0}},
		{"5.0.2-sync", "106", []string{noKeys, noTypes, byHand}, map[string]int{"away": 0, "local": 40}},
		{"upstream 5.1.0", "107", []string{noXC}, map[string]int{"away": 60, "local": 0}},
		{"5.0.2-sync, then upstream 5.1.0", "106,107", []string{byHand}, map[string]int{"away": 0, "local": 40}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			dsn := oldDatabase(t, tt.versions, tt.undo...)
			for start := 1; start <= 2; start++ { // the second start changes nothing
				db, err := OpenDB(SQLite, dsn)
				require.NoError(t, err)
				require.Equal(t, schemaVersion, getSchemaVersion(db))
				require.Equal(t, tt.want, crossCountryTimes(t, db), "start %d", start)

				var name, filters string
				var types sql.NullString
				require.NoError(t, db.QueryRow(`SELECT name, filters, aircraft_types FROM currency WHERE uuid = 'rule'`).Scan(&name, &filters, &types))
				require.Equal(t, "Made-up rule", name)
				require.Equal(t, "SEP", filters)
				require.Empty(t, types.String)

				var keys, versions int
				require.NoError(t, db.QueryRow(`SELECT COUNT(*) FROM api_keys`).Scan(&keys))
				require.Zero(t, keys)
				require.NoError(t, db.QueryRow(`SELECT COUNT(*) FROM metadata`).Scan(&versions))
				require.Equal(t, strings.Count(tt.versions, ",")+2, versions)
				require.NoError(t, db.Close())
			}
		})
	}
}
