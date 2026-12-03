package models

import "encoding/json"

// CurrencyPreset is a ready-made currency rule (fork addition). The rules count only the
// flights with single-engine or multi-engine time, so they work without aircraft categories:
// a sub-metric is summed only over the flights where the main metric is above zero.
type CurrencyPreset struct {
	ID          string   `json:"id"`
	Description string   `json:"description"`
	Default     bool     `json:"default"`
	Added       bool     `json:"added"`
	Rule        Currency `json:"rule"`
}

type presetSub struct {
	ID          string `json:"id"`
	Metric      string `json:"metric"`
	Comparison  string `json:"comparison"`
	TargetValue int    `json:"target_value"`
}

// presetRule builds a rule over the last `days` days. Time targets are in hours, as in the UI.
func presetRule(name, metric, comparison string, target, days int, subs ...presetSub) Currency {
	c := Currency{Name: name, Metric: metric, Comparison: comparison, TargetValue: target}
	c.TimeFrame.Unit = "days"
	c.TimeFrame.Value = days
	if len(subs) > 0 {
		raw, _ := json.Marshal(subs)
		c.SubMetrics = string(raw)
	}
	return c
}

func atLeast(id, metric string, target int) presetSub {
	return presetSub{ID: id, Metric: metric, Comparison: ">=", TargetValue: target}
}

// EASACurrencyPresets are the EASA Part-FCL aeroplane rules a logbook can show for CPL, SEP, MEP
// and IR holders. Rating expiry dates, proficiency checks and the medical are dates, not flight
// experience: they belong on the Licensing page.
var EASACurrencyPresets = []CurrencyPreset{
	{
		ID:          "easa_pax_sep",
		Description: "FCL.060(b)(1): 3 take-offs, approaches and landings in single-engine aeroplanes in the last 90 days, to carry passengers. Simulator sessions are not counted.",
		Default:     true,
		Rule:        presetRule("EASA passengers, SEP", "time.se_time", ">", 0, 90, atLeast("1", "landings.all", 3)),
	},
	{
		ID:          "easa_pax_mep",
		Description: "FCL.060(b)(1): 3 take-offs, approaches and landings in multi-engine aeroplanes in the last 90 days, to carry passengers. Simulator sessions are not counted.",
		Default:     true,
		Rule:        presetRule("EASA passengers, MEP", "time.me_time", ">", 0, 90, atLeast("1", "landings.all", 3)),
	},
	{
		ID:          "easa_night_pax_sep",
		Description: "FCL.060(b)(2): 1 night take-off, approach and landing in single-engine aeroplanes in the last 90 days, to carry passengers at night. Not needed while the IR is valid.",
		Rule:        presetRule("EASA night passengers, SEP", "time.se_time", ">", 0, 90, atLeast("1", "landings.night", 1)),
	},
	{
		ID:          "easa_night_pax_mep",
		Description: "FCL.060(b)(2): 1 night take-off, approach and landing in multi-engine aeroplanes in the last 90 days, to carry passengers at night. Not needed while the IR is valid.",
		Rule:        presetRule("EASA night passengers, MEP", "time.me_time", ">", 0, 90, atLeast("1", "landings.night", 1)),
	},
	{
		ID:          "easa_sep_revalidation",
		Description: "FCL.740.A(b)(1): to revalidate the SEP rating by experience, in the 12 months before it expires: 12 h in single-engine aeroplanes with 6 h as PIC, 12 take-offs and landings, and a training flight of 1 h with an instructor (logged as dual). Counted over the last 12 months.",
		Default:     true,
		Rule: presetRule("EASA SEP revalidation by experience", "time.se_time", ">=", 12, 365,
			atLeast("1", "time.pic_time", 6), atLeast("2", "landings.all", 12), atLeast("3", "time.dual_time", 1)),
	},
	{
		ID:          "easa_mep_sectors",
		Description: "FCL.740.A(a)(2): to revalidate the MEP rating, 10 route sectors in multi-engine aeroplanes during its 12-month validity (or 1 with an examiner). Landings are counted as sectors, over the last 12 months. The proficiency check itself is a date for the Licensing page.",
		Default:     true,
		Rule:        presetRule("EASA MEP route sectors", "time.me_time", ">", 0, 365, atLeast("1", "landings.all", 10)),
	},
}
