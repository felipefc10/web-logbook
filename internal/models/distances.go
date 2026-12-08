package models

import (
	"encoding/json"
	"math"
	"regexp"
	"strings"

	"github.com/vsimakhin/web-logbook/internal/utils"
)

// Fork: a flight's distance is stored when it is saved, worked out from the airport database of
// the instance that saved it. When that database is rebuilt (another source, or codes ANAC gave to
// other airfields), the stored distances are worked out again so they match the new coordinates.

var enrouteSplit = regexp.MustCompile(`[,;\s-]+`)

// RouteOf is the departure, the enroute airports and the arrival, as the web's calculateDistance.
func RouteOf(dep, arr, customFields, enrouteUUID string) []string {
	route := []string{dep}
	if enrouteUUID != "" && customFields != "" {
		var fields map[string]any
		if json.Unmarshal([]byte(customFields), &fields) == nil {
			if v, ok := fields[enrouteUUID].(string); ok {
				for _, c := range enrouteSplit.Split(v, -1) {
					if c = strings.ToUpper(strings.TrimSpace(c)); c != "" {
						route = append(route, c)
					}
				}
			}
		}
	}
	return append(route, arr)
}

// routeDistance sums the legs in nautical miles; ok is false when an airport is not in the database,
// so a flight is never given a distance to a place the database does not know.
func (m *DBModel) routeDistance(route []string) (d float64, ok bool) {
	for i := 0; i < len(route)-1; i++ {
		a, b := strings.TrimSpace(route[i]), strings.TrimSpace(route[i+1])
		if a == "" || b == "" || a == b {
			continue
		}
		dep, err1 := m.GetAirportByID(a)
		arr, err2 := m.GetAirportByID(b)
		if err1 != nil || err2 != nil || dep.ICAO+dep.IATA == "" || arr.ICAO+arr.IATA == "" {
			return 0, false
		}
		d += utils.Distance(dep.Lat, dep.Lon, arr.Lat, arr.Lon)
	}
	return d, true
}

// RecalculateDistances works out the distance of every flight without a recorded track again and
// stores the ones that changed. The writes go through the sync like any edit.
func (m *DBModel) RecalculateDistances() (changed int, err error) {
	fields, err := m.GetCustomFields()
	if err != nil {
		return 0, err
	}
	enroute := ""
	for _, f := range fields {
		if f.Type == "enroute" {
			enroute = f.UUID
			break
		}
	}

	ctx, cancel := m.ContextWithDefaultTimeout()
	defer cancel()
	rows, err := m.DB.QueryContext(ctx, `SELECT uuid, IFNULL(departure_place, ''), IFNULL(arrival_place, ''),
		IFNULL(custom_fields, ''), IFNULL(distance, 0) FROM logbook WHERE IFNULL(LENGTH(track), 0) = 0`)
	if err != nil {
		return 0, err
	}
	type update struct {
		uuid string
		d    float64
	}
	var updates []update
	for rows.Next() {
		var uuid, dep, arr, custom string
		var stored float64
		if err = rows.Scan(&uuid, &dep, &arr, &custom, &stored); err != nil {
			rows.Close()
			return 0, err
		}
		if dep == "" || arr == "" {
			continue // a simulator session
		}
		d, ok := m.routeDistance(RouteOf(dep, arr, custom, enroute))
		if ok && math.Abs(d-stored) > 0.5 {
			updates = append(updates, update{uuid, d})
		}
	}
	rows.Close()
	if err = rows.Err(); err != nil {
		return 0, err
	}

	tx, err := m.DB.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	for _, u := range updates {
		if _, err = tx.ExecContext(ctx, "UPDATE logbook SET distance = ? WHERE uuid = ?", u.d, u.uuid); err != nil {
			tx.Rollback()
			return 0, err
		}
	}
	return len(updates), tx.Commit()
}
