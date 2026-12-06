package models

// CrossCountryOf is the cross-country time a flight gets when nobody entered one (fork): the whole
// flight when it lands away from the departure aerodrome. A round trip that was cross-country gets
// its time by hand. The import uses it.
func CrossCountryOf(dep, arr string, total int) int {
	if dep != arr {
		return total
	}
	return 0
}
