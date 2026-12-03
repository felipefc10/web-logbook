package main

import (
	"reflect"
	"testing"

	"github.com/vsimakhin/web-logbook/internal/models"
)

func TestSelectFlights(t *testing.T) {
	flight := func(uuid string, total int) models.FlightRecord {
		var fr models.FlightRecord
		fr.UUID = uuid
		fr.Time.Total = total
		return fr
	}
	// Newest first, as GetFlightRecordsForExport returns them.
	records := []models.FlightRecord{flight("e", 50), flight("d", 40), flight("c", 30), flight("b", 20), flight("a", 10)}

	tests := []struct {
		name       string
		uuids      []string
		wantChosen []string
		wantOlder  int
	}{
		{"contiguous range", []string{"d", "c"}, []string{"d", "c"}, 30},
		{"gaps are not carried", []string{"e", "c"}, []string{"e", "c"}, 30},
		{"oldest flight chosen", []string{"a"}, []string{"a"}, 0},
		{"order of the request does not matter", []string{"b", "e"}, []string{"e", "b"}, 10},
		{"unknown uuids are skipped", []string{"x", "b"}, []string{"b"}, 10},
		{"nothing found", []string{"x"}, nil, 150},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			chosen, older := selectFlights(records, tt.uuids)
			var got []string
			for _, fr := range chosen {
				got = append(got, fr.UUID)
			}
			if !reflect.DeepEqual(got, tt.wantChosen) {
				t.Errorf("chosen = %v, want %v", got, tt.wantChosen)
			}
			if older.Time.Total != tt.wantOlder {
				t.Errorf("older total = %d, want %d", older.Time.Total, tt.wantOlder)
			}
		})
	}
}
