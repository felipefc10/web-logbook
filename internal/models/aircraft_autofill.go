package models

import (
	"context"
	"database/sql"
	"encoding/json"
)

// insertNewModelCategories adds the aircraft types the logbook has but aircraft_categories does not
// (fork). A new type starts with its SE or ME auto-fill switched on when its flights so far logged
// time in only that column, so its next flights fill it; the pilot can change the switch on the
// Aircrafts page. Types already in the table are never touched.
func insertNewModelCategories(ctx context.Context, tx *sql.Tx) error {
	rows, err := tx.QueryContext(ctx, `SELECT lv.aircraft_model,
			MAX(CAST(lv.se_time AS INTEGER) > 0), MAX(CAST(lv.me_time AS INTEGER) > 0)
		FROM logbook_view lv
			LEFT JOIN aircraft_categories ac ON lv.aircraft_model = ac.model
		WHERE lv.aircraft_model <> '' AND ac.model IS NULL
		GROUP BY lv.aircraft_model`)
	if err != nil {
		return err
	}
	type newModel struct {
		model    string
		autoFill []byte // nil leaves every switch off
	}
	var models []newModel
	for rows.Next() {
		var model string
		var se, me bool
		if err := rows.Scan(&model, &se, &me); err != nil {
			rows.Close()
			return err
		}
		models = append(models, newModel{model, prefilledAutoFill(se, me)})
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}

	for _, n := range models {
		// stored as UpdateAircraftModelsCategories stores it, so both devices write the same value
		if _, err := tx.ExecContext(ctx, `INSERT INTO aircraft_categories (model, categories, time_fields_auto_fill)
			VALUES (?, '', ?)`, n.model, n.autoFill); err != nil {
			return err
		}
	}
	return nil
}

// prefilledAutoFill is the auto-fill JSON for a type whose flights used SE time (se) and ME time (me):
// SE or ME on when only that one was used, nothing otherwise.
func prefilledAutoFill(se, me bool) []byte {
	if se == me {
		return nil
	}
	var c Category
	c.TimeFieldsAutoFill.SE = se
	c.TimeFieldsAutoFill.ME = me
	b, _ := json.Marshal(c.TimeFieldsAutoFill)
	return b
}
