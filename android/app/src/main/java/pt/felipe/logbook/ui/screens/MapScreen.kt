package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.data.formatTime
import pt.felipe.logbook.data.summary
import pt.felipe.logbook.ui.FlightMap
import pt.felipe.logbook.ui.Page
import pt.felipe.logbook.ui.Section
import pt.felipe.logbook.ui.enrouteOf

/**
 * Upstream's Map page: every route (or track) of the filtered flights, with the filters and their stats.
 * The map never sits in a scrolling page, so dragging it pans the map. Unfolded, filters and stats are a
 * column beside it; on the cover screen the map fills the page and they open from the filter button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen() {
    val (flights, filters) = rememberFilteredFlights("This Year")
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    var panel by remember { mutableStateOf(false) }
    val side: @Composable ColumnScope.() -> Unit = {
        filters()
        MapStats(flights)
    }
    Page("Map", scroll = false, actions = {
        if (!wide) IconButton({ panel = true }) { Icon(Icons.Outlined.FilterList, "Filters and stats") }
    }) {
        if (wide) Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(420.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = side)
            FlightMap(flights, height = null, modifier = Modifier.weight(1f).fillMaxHeight())
        } else {
            FlightMap(flights, height = null, modifier = Modifier.fillMaxSize())
        }
    }
    if (panel) ModalBottomSheet({ panel = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = side)
    }
}

/** The Map page's stats tiles (upstream's SummaryStats). */
@Composable
private fun MapStats(flights: List<JsonObject>) {
    val fields by Store.customFields.collectAsState()
    val countries = rememberCountries()
    val s = remember(flights, countries, fields) { summary(flights, { countries[it] }, ::enrouteOf, fields) }
    Section("Stats") {
        Tiles(listOf(
            "Total Time" to formatTime(s.totals.time.getValue("total_time"), Store.timeFormat, true),
            "Total Flights" to "${s.flights}",
            "Airports" to "${s.airports}",
            "Routes" to "${s.routes}",
            "Countries" to "${s.countries}",
            "Distance (nm)" to "%,.0f".format(s.totals.distance),
            "Landings (D/N)" to "${s.totals.landDay}/${s.totals.landNight}",
        ), columns = 2) // a side column or the cover screen: two fit
    }
}
