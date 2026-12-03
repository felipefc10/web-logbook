package models

import (
	"encoding/json"
	"strings"
	"testing"
)

func TestEASACurrencyPresetsAreWellFormed(t *testing.T) {
	ids, names := map[string]bool{}, map[string]bool{}
	for _, p := range EASACurrencyPresets {
		if ids[p.ID] || names[p.Rule.Name] {
			t.Errorf("%s: id or name used twice", p.ID)
		}
		ids[p.ID], names[p.Rule.Name] = true, true
		if !strings.HasPrefix(p.Rule.Metric, "time.") || p.Rule.TimeFrame.Unit != "days" || p.Rule.TimeFrame.Value <= 0 {
			t.Errorf("%s: unexpected metric or time frame %+v", p.ID, p.Rule)
		}
		var subs []presetSub
		if err := json.Unmarshal([]byte(p.Rule.SubMetrics), &subs); err != nil || len(subs) == 0 {
			t.Errorf("%s: sub-metrics %q: %v", p.ID, p.Rule.SubMetrics, err)
		}
	}
}
