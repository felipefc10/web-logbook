package models

import "testing"

func TestProcessFlightrecordCrossCountry(t *testing.T) {
	tests := []struct {
		name     string
		dep, arr string
		tags     string
		want     int
	}{
		{"another aerodrome", "LPVL", "LPPR", "", 60},
		{"local flight", "LPVL", "LPVL", "", 0},
		{"round trip tagged XC", "LPVL", "LPVL", "XC", 60},
		{"tag among others, any case", "LPVL", "LPVL", "night, xc ", 60},
		{"a tag that only contains XC", "LPVL", "LPVL", "XCountry", 0},
	}
	var m DBModel
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			var fr FlightRecord
			fr.Departure.Place, fr.Arrival.Place, fr.Tags = tt.dep, tt.arr, tt.tags
			fr.Time.Total = 60
			m.processFlightrecord(&fr)
			if fr.Time.CrossCountry != tt.want {
				t.Errorf("cc_time = %d, want %d", fr.Time.CrossCountry, tt.want)
			}
		})
	}
}
