package models

// ClearDataCaches drops the cached airports and distances after rows were
// changed outside the handlers (by the cloud sync).
func ClearDataCaches() {
	airportCache.Clear()
	distanceCache.Clear()
	authCache.Clear()
}
