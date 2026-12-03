package models

import "strings"

// CrossCountryOf is the cross-country time a flight gets when nobody entered one (fork): the whole
// flight when it lands away from the departure aerodrome, or when it is tagged "XC" (a round trip
// with a landing elsewhere). The engine worked it out this way on every read before cc_time was
// stored; the schema 106 migration and the import still use it.
func CrossCountryOf(dep, arr, tags string, total int) int {
	if dep != arr {
		return total
	}
	for _, t := range strings.Split(tags, ",") {
		if strings.EqualFold(strings.TrimSpace(t), "XC") {
			return total
		}
	}
	return 0
}
