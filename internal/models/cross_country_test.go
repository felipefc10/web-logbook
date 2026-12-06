package models

import "testing"

func TestCrossCountryOf(t *testing.T) {
	tests := []struct {
		name     string
		dep, arr string
		want     int
	}{
		{"another aerodrome", "LPVL", "LPPR", 60},
		{"local flight", "LPVL", "LPVL", 0},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := CrossCountryOf(tt.dep, tt.arr, 60); got != tt.want {
				t.Errorf("cc_time = %d, want %d", got, tt.want)
			}
		})
	}
}
