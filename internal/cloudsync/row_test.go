package cloudsync

import (
	"context"
	"database/sql"
	"path/filepath"
	"testing"

	_ "modernc.org/sqlite"
)

// A v4 database has logbook.signature NOT NULL with an empty default; a phone set up on v5
// sends NULL for an unsigned flight. The write must take the default.
func TestWriteRowNullIntoOlderNotNullColumn(t *testing.T) {
	ctx := context.Background()
	db, err := sql.Open("sqlite", filepath.Join(t.TempDir(), "t.sql"))
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	if _, err := db.Exec(`CREATE TABLE logbook (uuid TEXT PRIMARY KEY, signature TEXT NOT NULL DEFAULT '',
		pic_time INT NOT NULL DEFAULT 0, remarks TEXT)`); err != nil {
		t.Fatal(err)
	}
	tbl := table{name: "logbook", pk: "uuid"}
	write := func(r Row) {
		t.Helper()
		tx, err := db.BeginTx(ctx, nil)
		if err != nil {
			t.Fatal(err)
		}
		defer tx.Rollback()
		if err := writeRow(ctx, tx, tbl, r); err != nil {
			t.Fatal(err)
		}
		if err := tx.Commit(); err != nil {
			t.Fatal(err)
		}
	}
	read := func() (string, int64, sql.NullString) {
		t.Helper()
		var s string
		var p int64
		var rem sql.NullString
		if err := db.QueryRow(`SELECT signature, pic_time, remarks FROM logbook WHERE uuid = 'a'`).Scan(&s, &p, &rem); err != nil {
			t.Fatal(err)
		}
		return s, p, rem
	}

	write(Row{"uuid": "a", "signature": nil, "pic_time": nil, "remarks": nil})
	if s, p, rem := read(); s != "" || p != 0 || rem.Valid {
		t.Fatalf("insert: got %q %d %v", s, p, rem)
	}

	write(Row{"uuid": "a", "signature": "sig", "pic_time": int64(60), "remarks": "x"})
	write(Row{"uuid": "a", "signature": nil, "pic_time": nil, "remarks": nil})
	if s, p, rem := read(); s != "" || p != 0 || rem.Valid {
		t.Fatalf("update: got %q %d %v", s, p, rem)
	}
}

func TestSameRowNullEqualsEmptyText(t *testing.T) {
	tbl := table{name: "logbook", pk: "uuid"}
	if !sameRow(tbl, Row{"uuid": "a", "signature": nil}, Row{"uuid": "a", "signature": ""}) {
		t.Fatal("NULL and '' should be the same signature")
	}
	if sameRow(tbl, Row{"uuid": "a", "signature": nil}, Row{"uuid": "a", "signature": "sig"}) {
		t.Fatal("NULL and a signature differ")
	}
}
