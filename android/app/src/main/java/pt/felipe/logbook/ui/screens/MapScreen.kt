package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.FilterListOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.data.formatTime
import pt.felipe.logbook.data.summary
import pt.felipe.logbook.ui.FlightMap
import pt.felipe.logbook.ui.HANDLE
import pt.felipe.logbook.ui.ResizeHandle
import pt.felipe.logbook.ui.Page
import pt.felipe.logbook.ui.Section
import pt.felipe.logbook.ui.enrouteOf

// The filters panel on the unfolded screen (dp): dragged below HIDE_BELOW it slides away.
private const val PANEL_MIN = 400f // the date fields fit on one line
private const val PANEL_DEFAULT = 420f
private const val PANEL_HIDE_BELOW = 160f

/**
 * Upstream's Map page: every route (or track) of the filtered flights, with the filters and their stats.
 * The map never sits in a scrolling page, so dragging it pans the map. Unfolded, filters and stats are a
 * panel beside it, resized or slid away with the handle on its edge (as the sidebar) or the filter
 * button; on the cover screen the map fills the page and they open from the filter button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen() {
    val (flights, filters) = rememberFilteredFlights("This Year")
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    var sheet by remember { mutableStateOf(false) }
    val prefs = LocalContext.current.getSharedPreferences("ui", 0)
    var shown by remember { mutableStateOf(prefs.getBoolean("map_panel_shown", true)) }
    var width by remember { mutableFloatStateOf(prefs.getFloat("map_panel_width", PANEL_DEFAULT)) }
    var dragged by remember { mutableStateOf<Float?>(null) } // the panel's width while the handle is held
    fun show(on: Boolean) { shown = on; prefs.edit().putBoolean("map_panel_shown", on).apply() }
    val side: @Composable ColumnScope.() -> Unit = {
        filters()
        MapStats(flights)
    }
    Page("Map", scroll = false, actions = {
        if (!wide) IconButton({ sheet = true }) { Icon(Icons.Outlined.FilterList, "Filters and stats") }
        else IconButton({ show(!shown) }) {
            if (shown) Icon(Icons.Outlined.FilterListOff, "Hide filters and stats")
            else Icon(Icons.Outlined.FilterList, "Show filters and stats")
        }
    }) {
        if (wide) {
            val density = LocalDensity.current
            var left by remember { mutableFloatStateOf(0f) }
            var rowWidth by remember { mutableFloatStateOf(1000f) }
            val max = maxOf(PANEL_MIN, rowWidth - 200f) // the map keeps at least 200 dp
            val slid by animateFloatAsState(if (shown) width.coerceAtMost(max) else 0f, label = "map panel")
            val w = dragged?.coerceIn(0f, max) ?: slid
            Row(Modifier.fillMaxSize().onGloballyPositioned {
                left = it.positionInWindow().x
                rowWidth = with(density) { it.size.width.toDp().value }
            }) {
                if (w > 0f) Box(Modifier.width(w.dp).fillMaxHeight().clipToBounds()) {
                    // The panel keeps its width while it slides, as a drawer does, instead of squeezing.
                    Column(Modifier.requiredWidth(maxOf(w, PANEL_MIN).dp).align(Alignment.CenterEnd).fillMaxHeight()
                        .verticalScroll(rememberScrollState()).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp), content = side)
                }
                ResizeHandle(
                    onDrag = { x -> dragged = with(density) { (x - left).toDp().value } - HANDLE / 2 },
                    onEnd = {
                        val raw = dragged ?: return@ResizeHandle
                        dragged = null
                        if (raw < PANEL_HIDE_BELOW) show(false)
                        else {
                            width = raw.coerceIn(PANEL_MIN, max); prefs.edit().putFloat("map_panel_width", width).apply()
                            show(true)
                        }
                    },
                    description = "Resize filters and stats",
                )
                FlightMap(flights, height = null, modifier = Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            FlightMap(flights, height = null, modifier = Modifier.fillMaxSize())
        }
    }
    if (sheet) ModalBottomSheet({ sheet = false }) {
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
