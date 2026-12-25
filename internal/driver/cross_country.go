package driver

import (
	"context"
	"database/sql"
	"fmt"
	"strings"
	"time"

	"github.com/vsimakhin/web-logbook/internal/models"
)

// crossCountryMissing reports whether a database at this schema version has no stored cross-country
// time yet. The fork added logbook.cc_time in 106; upstream's own 107 (5.1.0) does not have it, unless
// the fork had the database before.
func crossCountryMissing(db *sql.DB, version int) bool {
	if version != 107 {
		return version < 106
	}
	var fork bool
	err := db.QueryRow(`SELECT EXISTS (SELECT 1 FROM metadata WHERE version = '106')`).Scan(&fork)
	return err == nil && !fork
}

// legacyCrossCountry is the rule the engine used before schema 106: away from the departure, or
// tagged "XC" (the owner's round trips with a landing elsewhere, before cc_time could be entered).
func legacyCrossCountry(dep, arr, tags string, total int) int {
	for _, t := range strings.Split(tags, ",") {
		if strings.EqualFold(strings.TrimSpace(t), "XC") {
			return total
		}
	}
	return models.CrossCountryOf(dep, arr, total)
}

// fillCrossCountry runs once, when cc_time is added: it stores the cross-country time the engine
// used to work out on every read, so totals do not change. On a synced instance the filled flights
// are queued for upload too, so a new device gets them from the cloud; the triggers of the
// previous start do not watch cc_time yet.
func fillCrossCountry(db *sql.DB) error {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Minute)
	defer cancel()

	rows, err := db.QueryContext(ctx, `SELECT uuid, IFNULL(departure_place, ''), IFNULL(arrival_place, ''),
		IFNULL(tags, ''), total_time FROM logbook WHERE cc_time = 0`)
	if err != nil {
		return err
	}
	type fill struct {
		uuid string
		xc   int
	}
	var fills []fill
	for rows.Next() {
		var uuid, dep, arr, tags string
		var total int
		if err := rows.Scan(&uuid, &dep, &arr, &tags, &total); err != nil {
			rows.Close()
			return err
		}
		if xc := legacyCrossCountry(dep, arr, tags, total); xc > 0 {
			fills = append(fills, fill{uuid, xc})
		}
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}
	if len(fills) == 0 {
		return nil
	}

	var outbox int
	_ = db.QueryRowContext(ctx, `SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'cloudsync_outbox'`).Scan(&outbox)

	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	now := time.Now().UnixMilli()
	for _, f := range fills {
		if _, err := tx.ExecContext(ctx, `UPDATE logbook SET cc_time = ? WHERE uuid = ?`, f.xc, f.uuid); err != nil {
			return err
		}
		if outbox > 0 {
			if _, err := tx.ExecContext(ctx, `INSERT INTO cloudsync_outbox (tbl, pk, changed_at) VALUES ('logbook', ?, ?)
				ON CONFLICT (tbl, pk) DO UPDATE SET changed_at = excluded.changed_at`, f.uuid, now); err != nil {
				return err
			}
		}
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	fmt.Printf("Cross-country time stored for %d flights\n", len(fills))
	return nil
}
