package models

import (
	"reflect"
	"testing"
)

func TestRouteOf(t *testing.T) {
	tests := []struct {
		name, custom, uuid string
		want               []string
	}{
		{"no enroute field", `{"x":"SBRF"}`, "", []string{"SBPA", "SNEE"}},
		{"enroute stops", `{"e":"sbrf, SIFC;sbjp-SBKG"}`, "e", []string{"SBPA", "SBRF", "SIFC", "SBJP", "SBKG", "SNEE"}},
		{"empty enroute", `{"e":""}`, "e", []string{"SBPA", "SNEE"}},
		{"no custom fields", "", "e", []string{"SBPA", "SNEE"}},
		{"bad json", "{", "e", []string{"SBPA", "SNEE"}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := RouteOf("SBPA", "SNEE", tt.custom, tt.uuid); !reflect.DeepEqual(got, tt.want) {
				t.Errorf("RouteOf = %v, want %v", got, tt.want)
			}
		})
	}
}
