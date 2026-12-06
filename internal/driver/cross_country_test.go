package driver

import "testing"

func TestLegacyCrossCountry(t *testing.T) {
	tests := []struct {
		name           string
		dep, arr, tags string
		want           int
	}{
		{"another aerodrome", "LPVL", "LPPR", "", 60},
		{"local flight", "LPVL", "LPVL", "", 0},
		{"round trip tagged XC", "LPVL", "LPVL", "XC", 60},
		{"tag among others, any case", "LPVL", "LPVL", "night, xc ", 60},
		{"a tag that only contains XC", "LPVL", "LPVL", "XCountry", 0},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := legacyCrossCountry(tt.dep, tt.arr, tt.tags, 60); got != tt.want {
				t.Errorf("cc_time = %d, want %d", got, tt.want)
			}
		})
	}
}
