package cloudsync

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strconv"
	"strings"
)

// remoteDoc is one row as stored in Firestore.
type remoteDoc struct {
	name       string // full document name
	updateTime string
	table      string
	pk         string
	data       Row // nil for a deleted row
	changedAt  int64
	device     string
	deviceName string
	serverTime string
}

// errPrecondition means another instance changed a row since this one last
// saw it; the row is pulled (and checked for a conflict) before it is pushed.
var errPrecondition = errors.New("cloudsync: row changed remotely")

type firestore struct {
	base    string // e.g. https://firestore.googleapis.com/v1
	project string
	http    *http.Client
}

func (f *firestore) root() string {
	return "projects/" + f.project + "/databases/(default)/documents"
}

func (f *firestore) userPath(uid string) string {
	return f.root() + "/users/" + uid
}

func docID(tbl, pk string) string {
	return tbl + "~" + base64.RawURLEncoding.EncodeToString([]byte(pk))
}

func (f *firestore) call(ctx context.Context, token, path string, body any, out any) error {
	b, err := json.Marshal(body)
	if err != nil {
		return err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, f.base+"/"+path, bytes.NewReader(b))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+token)
	resp, err := f.http.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(resp.Body)
	if err != nil {
		return err
	}
	if resp.StatusCode != http.StatusOK {
		if strings.Contains(string(raw), "FAILED_PRECONDITION") || strings.Contains(string(raw), "ALREADY_EXISTS") {
			return errPrecondition
		}
		return fmt.Errorf("cloudsync: firestore %s: %s: %s", path, resp.Status, truncate(string(raw), 300))
	}
	return json.Unmarshal(raw, out)
}

func truncate(s string, n int) string {
	if len(s) > n {
		return s[:n] + "..."
	}
	return s
}

// pushItem is one row to write; data nil writes a tombstone. lastSeen is the
// update time this instance last saw for the document ("" = never seen).
type pushItem struct {
	table     string
	pk        string
	data      Row
	changedAt int64
	lastSeen  string
}

// commit writes the rows atomically and returns each document's new update time.
func (f *firestore) commit(ctx context.Context, token, uid, device, deviceName string, items []pushItem) ([]string, error) {
	var writes []any
	for _, it := range items {
		fields := map[string]any{
			"t":    strVal(it.table),
			"k":    strVal(it.pk),
			"c":    map[string]any{"integerValue": strconv.FormatInt(it.changedAt, 10)},
			"del":  map[string]any{"booleanValue": it.data == nil},
			"dev":  strVal(device),
			"devn": strVal(deviceName),
		}
		if it.data != nil {
			fields["d"] = map[string]any{"mapValue": map[string]any{"fields": encodeFields(it.data)}}
		}
		pre := map[string]any{"exists": false}
		if it.lastSeen != "" {
			pre = map[string]any{"updateTime": it.lastSeen}
		}
		writes = append(writes, map[string]any{
			"update":          map[string]any{"name": f.userPath(uid) + "/rows/" + docID(it.table, it.pk), "fields": fields},
			"currentDocument": pre,
			"updateTransforms": []any{
				map[string]any{"fieldPath": "s", "setToServerValue": "REQUEST_TIME"},
			},
		})
	}
	var out struct {
		WriteResults []struct {
			UpdateTime string `json:"updateTime"`
		} `json:"writeResults"`
	}
	if err := f.call(ctx, token, f.root()+":commit", map[string]any{"writes": writes}, &out); err != nil {
		return nil, err
	}
	if len(out.WriteResults) != len(items) {
		return nil, fmt.Errorf("cloudsync: commit returned %d results for %d writes", len(out.WriteResults), len(items))
	}
	times := make([]string, len(items))
	for i, r := range out.WriteResults {
		times[i] = r.UpdateTime
	}
	return times, nil
}

// changesAfter returns up to limit documents written after the cursor, in
// server-time order. Writes of one commit share a server time, so the document
// name breaks ties and no document is skipped at a page boundary.
func (f *firestore) changesAfter(ctx context.Context, token, uid, curTime, curName string, limit int) ([]remoteDoc, error) {
	q := map[string]any{
		"from": []any{map[string]any{"collectionId": "rows"}},
		"orderBy": []any{
			map[string]any{"field": map[string]any{"fieldPath": "s"}, "direction": "ASCENDING"},
			map[string]any{"field": map[string]any{"fieldPath": "__name__"}, "direction": "ASCENDING"},
		},
		"limit": limit,
	}
	if curTime != "" {
		q["startAt"] = map[string]any{
			"values": []any{
				map[string]any{"timestampValue": curTime},
				map[string]any{"referenceValue": curName},
			},
			"before": false,
		}
	}
	var out []struct {
		Document *document `json:"document"`
	}
	if err := f.call(ctx, token, f.userPath(uid)+":runQuery", map[string]any{"structuredQuery": q}, &out); err != nil {
		return nil, err
	}
	var found []*document
	for _, r := range out {
		found = append(found, r.Document)
	}
	return remoteDocs(found)
}

// get returns the documents of the rows pks of one table; a row the cloud does not have is left out.
func (f *firestore) get(ctx context.Context, token, uid, tbl string, pks []string) ([]remoteDoc, error) {
	if len(pks) == 0 {
		return nil, nil
	}
	var names []string
	for _, pk := range pks {
		names = append(names, f.userPath(uid)+"/rows/"+docID(tbl, pk))
	}
	var out []struct {
		Found *document `json:"found"`
	}
	if err := f.call(ctx, token, f.root()+":batchGet", map[string]any{"documents": names}, &out); err != nil {
		return nil, err
	}
	var found []*document
	for _, r := range out {
		found = append(found, r.Found)
	}
	return remoteDocs(found)
}

// document is a document as Firestore's API returns it.
type document struct {
	Name       string                     `json:"name"`
	Fields     map[string]json.RawMessage `json:"fields"`
	UpdateTime string                     `json:"updateTime"`
}

func remoteDocs(found []*document) ([]remoteDoc, error) {
	var docs []remoteDoc
	for _, r := range found {
		if r == nil {
			continue
		}
		d := remoteDoc{name: r.Name, updateTime: r.UpdateTime}
		fields := map[string]any{}
		for k, raw := range r.Fields {
			v, err := decodeValue(raw)
			if err != nil {
				return nil, fmt.Errorf("cloudsync: %s field %s: %w", d.name, k, err)
			}
			fields[k] = v
		}
		d.table, _ = fields["t"].(string)
		d.pk, _ = fields["k"].(string)
		d.changedAt, _ = fields["c"].(int64)
		d.device, _ = fields["dev"].(string)
		d.deviceName, _ = fields["devn"].(string)
		d.serverTime, _ = fields["s"].(string)
		deleted, _ := fields["del"].(bool)
		if !deleted {
			m, _ := fields["d"].(map[string]any)
			d.data = Row{}
			for k, v := range m {
				d.data[k] = v
			}
		}
		docs = append(docs, d)
	}
	return docs, nil
}

func strVal(s string) map[string]any {
	return map[string]any{"stringValue": s}
}

func encodeFields(r Row) map[string]any {
	out := map[string]any{}
	for k, v := range r {
		out[k] = encodeValue(v)
	}
	return out
}

func encodeValue(v any) map[string]any {
	switch x := normalize(v).(type) {
	case nil:
		return map[string]any{"nullValue": nil}
	case int64:
		return map[string]any{"integerValue": strconv.FormatInt(x, 10)}
	case float64:
		return map[string]any{"doubleValue": x}
	case string:
		return strVal(x)
	case []byte:
		return map[string]any{"bytesValue": base64.StdEncoding.EncodeToString(x)}
	default:
		return strVal(fmt.Sprint(x))
	}
}

func decodeValue(raw json.RawMessage) (any, error) {
	var v struct {
		Null      *json.RawMessage `json:"nullValue"`
		Int       *string          `json:"integerValue"`
		Double    *json.Number     `json:"doubleValue"`
		String    *string          `json:"stringValue"`
		Bytes     *string          `json:"bytesValue"`
		Bool      *bool            `json:"booleanValue"`
		Timestamp *string          `json:"timestampValue"`
		Map       *struct {
			Fields map[string]json.RawMessage `json:"fields"`
		} `json:"mapValue"`
	}
	if err := json.Unmarshal(raw, &v); err != nil {
		return nil, err
	}
	switch {
	case v.Int != nil:
		return strconv.ParseInt(*v.Int, 10, 64)
	case v.Double != nil:
		return v.Double.Float64()
	case v.String != nil:
		return *v.String, nil
	case v.Bytes != nil:
		return base64.StdEncoding.DecodeString(*v.Bytes)
	case v.Bool != nil:
		return *v.Bool, nil
	case v.Timestamp != nil:
		return *v.Timestamp, nil
	case v.Map != nil:
		m := map[string]any{}
		for k, r := range v.Map.Fields {
			x, err := decodeValue(r)
			if err != nil {
				return nil, err
			}
			m[k] = x
		}
		return m, nil
	}
	return nil, nil
}
