package cloudsync

import (
	"bytes"
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"reflect"
	"strings"
	"time"
)

// Row is one table row as column -> value, with values of the kinds SQLite
// returns: int64, float64, string, []byte or nil.
type Row map[string]any

// localOnlySettings are the keys of the settings JSON that stay on each
// instance: every instance keeps its own login.
var localOnlySettings = []string{"auth_enabled", "login", "password", "hash", "secret_key"}

func normalize(v any) any {
	switch x := v.(type) {
	case int:
		return int64(x)
	case int32:
		return int64(x)
	case bool:
		if x {
			return int64(1)
		}
		return int64(0)
	case time.Time:
		return x.UTC().Format("2006-01-02 15:04:05")
	default:
		return v
	}
}

// readRow reads one row; it returns nil, nil when the row does not exist.
func readRow(ctx context.Context, q queryer, t table, pk string) (Row, error) {
	rows, err := q.QueryContext(ctx, fmt.Sprintf(`SELECT * FROM %s WHERE %s = ?`, t.name, t.pk), pk)
	if err != nil {
		return nil, fmt.Errorf("cloudsync: read %s/%s: %w", t.name, pk, err)
	}
	defer rows.Close()
	if !rows.Next() {
		return nil, rows.Err()
	}
	cols, err := rows.Columns()
	if err != nil {
		return nil, err
	}
	vals := make([]any, len(cols))
	ptrs := make([]any, len(cols))
	for i := range vals {
		ptrs[i] = &vals[i]
	}
	if err := rows.Scan(ptrs...); err != nil {
		return nil, err
	}
	r := Row{}
	for i, c := range cols {
		r[c] = normalize(vals[i])
	}
	if t.name == "settings2" {
		if err := stripLocalSettings(r); err != nil {
			return nil, err
		}
	}
	return r, nil
}

func stripLocalSettings(r Row) error {
	s, ok := r["settings"].(string)
	if !ok || s == "" {
		return nil
	}
	var m map[string]any
	if err := json.Unmarshal([]byte(s), &m); err != nil {
		return fmt.Errorf("cloudsync: settings json: %w", err)
	}
	for _, k := range localOnlySettings {
		delete(m, k)
	}
	b, err := json.Marshal(m)
	if err != nil {
		return err
	}
	r["settings"] = string(b)
	return nil
}

// keepLocalSettings copies this instance's login keys into incoming settings.
func keepLocalSettings(ctx context.Context, tx *sql.Tx, r Row) error {
	s, ok := r["settings"].(string)
	if !ok {
		return nil
	}
	var incoming map[string]any
	if err := json.Unmarshal([]byte(s), &incoming); err != nil {
		return fmt.Errorf("cloudsync: incoming settings json: %w", err)
	}
	var local string
	err := tx.QueryRowContext(ctx, `SELECT settings FROM settings2 WHERE id = ?`, r["id"]).Scan(&local)
	if err != nil && err != sql.ErrNoRows {
		return err
	}
	if local != "" {
		var cur map[string]any
		if err := json.Unmarshal([]byte(local), &cur); err == nil {
			for _, k := range localOnlySettings {
				if v, ok := cur[k]; ok {
					incoming[k] = v
				}
			}
		}
	}
	b, err := json.Marshal(incoming)
	if err != nil {
		return err
	}
	r["settings"] = string(b)
	return nil
}

// writeRow inserts or updates a row with the columns this instance knows.
// Columns the sender lacks keep their local value, so instances on slightly
// different upstream versions can still sync.
//
// A database made by an older upstream version can have NOT NULL where a newer
// one allows NULL (logbook.signature from v4). A NULL sent to such a column
// takes the column's default instead.
func writeRow(ctx context.Context, tx *sql.Tx, t table, r Row) error {
	cols, err := columnInfo(ctx, tx, t.name)
	if err != nil {
		return err
	}
	if t.name == "settings2" {
		if err := keepLocalSettings(ctx, tx, r); err != nil {
			return err
		}
	}
	var names, marks, sets []string
	var args []any
	for _, c := range cols {
		v, ok := r[c.name]
		if !ok {
			continue
		}
		mark := "?"
		if v == nil && c.notNull && c.dflt.Valid {
			mark = "COALESCE(?, " + c.dflt.String + ")" // the default is SQL from our own schema
		}
		names = append(names, fmt.Sprintf("%q", c.name))
		marks = append(marks, mark)
		args = append(args, v)
		if c.name != t.pk {
			sets = append(sets, fmt.Sprintf("%q = excluded.%q", c.name, c.name))
		}
	}
	if _, ok := r[t.pk]; !ok {
		return fmt.Errorf("cloudsync: %s row without %s", t.name, t.pk)
	}
	q := fmt.Sprintf(`INSERT INTO %s (%s) VALUES (%s)`, t.name, strings.Join(names, ", "), strings.Join(marks, ", "))
	if len(sets) > 0 {
		q += fmt.Sprintf(` ON CONFLICT(%s) DO UPDATE SET %s`, t.pk, strings.Join(sets, ", "))
	} else {
		q += ` ON CONFLICT DO NOTHING`
	}
	_, err = tx.ExecContext(ctx, q, args...)
	if err != nil {
		return fmt.Errorf("cloudsync: write %s: %w", t.name, err)
	}
	return nil
}

type colInfo struct {
	name    string
	notNull bool
	dflt    sql.NullString // the default as SQL text; not valid when the column has none
}

// columnInfo is columns with each column's NOT NULL and default.
func columnInfo(ctx context.Context, q queryer, name string) ([]colInfo, error) {
	rows, err := q.QueryContext(ctx, fmt.Sprintf(`SELECT name, "notnull", dflt_value FROM pragma_table_info('%s')`, name))
	if err != nil {
		return nil, fmt.Errorf("cloudsync: columns of %s: %w", name, err)
	}
	defer rows.Close()
	var cols []colInfo
	for rows.Next() {
		var c colInfo
		if err := rows.Scan(&c.name, &c.notNull, &c.dflt); err != nil {
			return nil, err
		}
		cols = append(cols, c)
	}
	if len(cols) == 0 {
		return nil, fmt.Errorf("cloudsync: table %s not found", name)
	}
	return cols, rows.Err()
}

func deleteRow(ctx context.Context, tx *sql.Tx, t table, pk string) error {
	_, err := tx.ExecContext(ctx, fmt.Sprintf(`DELETE FROM %s WHERE %s = ?`, t.name, t.pk), pk)
	return err
}

// sameRow reports whether two versions hold the same data in the columns both
// have. nil means deleted.
func sameRow(t table, a, b Row) bool {
	if a == nil || b == nil {
		return a == nil && b == nil
	}
	for k, av := range a {
		bv, ok := b[k]
		if !ok {
			continue
		}
		if t.name == "settings2" && k == "settings" {
			if !sameJSON(av, bv) {
				return false
			}
			continue
		}
		if !sameValue(av, bv) {
			return false
		}
	}
	return true
}

func sameValue(a, b any) bool {
	a, b = normalize(a), normalize(b)
	// NULL and an empty text are the same to the app, and writeRow stores NULL
	// as the default ('') of a NOT NULL text column.
	if (a == nil && b == "") || (a == "" && b == nil) {
		return true
	}
	if ab, ok := a.([]byte); ok {
		bb, ok := b.([]byte)
		return ok && bytes.Equal(ab, bb)
	}
	// SQLite can return 1 and 1.0 for the same stored number.
	if af, ok := toFloat(a); ok {
		if bf, ok := toFloat(b); ok {
			return af == bf
		}
	}
	return reflect.DeepEqual(a, b)
}

func toFloat(v any) (float64, bool) {
	switch x := v.(type) {
	case int64:
		return float64(x), true
	case float64:
		return x, true
	}
	return 0, false
}

func sameJSON(a, b any) bool {
	as, aok := a.(string)
	bs, bok := b.(string)
	if !aok || !bok {
		return sameValue(a, b)
	}
	var am, bm any
	if json.Unmarshal([]byte(as), &am) != nil || json.Unmarshal([]byte(bs), &bm) != nil {
		return as == bs
	}
	return reflect.DeepEqual(am, bm)
}

// rowHash identifies a row's content. The hash of the last version both sides
// agreed on is the merge base: a local row still equal to it has no edit of its
// own, so a remote change is not a conflict.
func rowHash(r Row) string {
	if r == nil {
		return "deleted"
	}
	js, err := encodeJSON(r) // map keys are sorted by encoding/json
	if err != nil {
		return ""
	}
	sum := sha256.Sum256([]byte(js))
	return hex.EncodeToString(sum[:])
}

// encodeJSON stores a row as JSON for the conflicts table; bytes are wrapped
// so they come back as bytes.
func encodeJSON(r Row) (string, error) {
	if r == nil {
		return "", nil
	}
	m := map[string]any{}
	for k, v := range r {
		if b, ok := v.([]byte); ok {
			m[k] = map[string]string{"$b64": base64.StdEncoding.EncodeToString(b)}
			continue
		}
		m[k] = v
	}
	b, err := json.Marshal(m)
	return string(b), err
}

func decodeJSON(s string) (Row, error) {
	if s == "" {
		return nil, nil
	}
	d := json.NewDecoder(strings.NewReader(s))
	d.UseNumber()
	var m map[string]any
	if err := d.Decode(&m); err != nil {
		return nil, err
	}
	r := Row{}
	for k, v := range m {
		switch x := v.(type) {
		case json.Number:
			if i, err := x.Int64(); err == nil {
				r[k] = i
			} else if f, err := x.Float64(); err == nil {
				r[k] = f
			} else {
				r[k] = x.String()
			}
		case map[string]any:
			if s, ok := x["$b64"].(string); ok {
				b, err := base64.StdEncoding.DecodeString(s)
				if err != nil {
					return nil, err
				}
				r[k] = b
			} else {
				r[k] = nil
			}
		case bool:
			r[k] = normalize(x)
		default:
			r[k] = v
		}
	}
	return r, nil
}
