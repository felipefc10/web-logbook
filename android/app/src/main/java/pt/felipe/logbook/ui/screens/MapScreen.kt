package pt.felipe.logbook.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import pt.felipe.logbook.ui.FlightMap
import pt.felipe.logbook.ui.Page

/** Every route (or track) in the chosen period, as upstream's Map page. */
@Composable
fun MapScreen() {
    val (flights, filters) = rememberFilteredFlights()
    Page("Map") {
        filters()
        FlightMap(flights, height = 520.dp)
    }
}
