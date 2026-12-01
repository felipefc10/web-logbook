package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.data.*
import pt.felipe.logbook.engine.list
import pt.felipe.logbook.engine.str
import pt.felipe.logbook.ui.*
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/** Date range, aircraft type and tag filters, as upstream's Filters panel. */
@Composable
fun rememberFilteredFlights(default: String = "All Time"): Pair<List<JsonObject>, @Composable () -> Unit> {
    val flights by Store.flights.collectAsState()
    var range by remember { mutableStateOf(default) }
    var type by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf("") }
    val ranges = remember { quickRanges() }
    val (_, from, to) = ranges.first { it.first == range }
    val shown = remember(flights, range, type, tag) {
        flights.filter { f ->
            val d = runCatching { LocalDate.parse(f.str("date")) }.getOrNull() ?: return@filter false
            !d.isBefore(from) && !d.isAfter(to) &&
                (type.isEmpty() || f.str("aircraft.model") == type) &&
                (tag.isEmpty() || tag in f.str("tags").split(',').map { it.trim() })
        }
    }
    val ui: @Composable () -> Unit = {
        Section("Filters") {
            Select("Period", range, ranges.map { it.first to it.first }, { range = it })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Select("Aircraft type", type, listOf("" to "All") + flights.map { it.str("aircraft.model") }.filter { it.isNotEmpty() }.distinct().sorted().map { it to it }, { type = it }, Modifier.weight(1f))
                Select("Tag", tag, listOf("" to "All") + flights.flatMap { it.str("tags").split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted().map { it to it }, { tag = it }, Modifier.weight(1f))
            }
        }
    }
    return shown to ui
}

@Composable
private fun Tile(title: String, value: String, modifier: Modifier) {
    OutlinedCard(modifier.fillMaxHeight()) {
        Column(Modifier.padding(10.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 2, color = MaterialTheme.colorScheme.secondary)
            Text(value, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun Tiles(items: List<Pair<String, String>>) {
    val cols = if (LocalConfiguration.current.screenWidthDp >= 600) 4 else 2
    items.chunked(cols).forEach { row ->
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (t, v) -> Tile(t, v, Modifier.weight(1f)) }
            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
fun StatsDashboardScreen() {
    val (flights, filters) = rememberFilteredFlights()
    val fields by Store.customFields.collectAsState()
    var countries by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) {
        runCatching {
            countries = Store.api().get("/api/airport/visited-list").list.filterIsInstance<JsonObject>().associate { it.str("icao") to it.str("country") }
        }
    }
    val s = remember(flights, countries, fields) { summary(flights, { countries[it] }, ::enrouteOf, fields) }
    val tf = Store.timeFormat
    val n: (String) -> String = { Store.fieldNameF(it) }
    Page("Stats") {
        filters()
        Section("Stats") {
            Tiles(listOf(
                n("total") to formatTime(s.totals.time.getValue("total_time"), tf, true), n("se") to formatTime(s.totals.time.getValue("se_time"), tf, true),
                n("me") to formatTime(s.totals.time.getValue("me_time"), tf, true), n("mcc") to formatTime(s.totals.time.getValue("mcc_time"), tf, true),
                n("night") to formatTime(s.totals.time.getValue("night_time"), tf, true), n("ifr") to formatTime(s.totals.time.getValue("ifr_time"), tf, true),
                n("pic") to formatTime(s.totals.time.getValue("pic_time"), tf, true), n("cop") to formatTime(s.totals.time.getValue("co_pilot_time"), tf, true),
                n("dual") to formatTime(s.totals.time.getValue("dual_time"), tf, true), n("instr") to formatTime(s.totals.time.getValue("instructor_time"), tf, true),
                "Cross-Country" to formatTime(s.totals.time.getValue("cc_time"), tf, true), "${n("fstd")} ${n("sim_time")}" to formatTime(s.totals.sim, tf, true),
                "${n("landings")} (${n("land_day")}/${n("land_night")})" to "${s.totals.landDay}/${s.totals.landNight}",
            ))
            HorizontalDivider()
            Tiles(listOf(
                "Total Flights" to "${s.flights}", "Sim Sessions" to "${s.simSessions}", "Airports" to "${s.airports}", "Routes" to "${s.routes}",
                "Countries" to "${s.countries}", "Aircrafts" to "${s.aircraftRegs}", "Aircraft Types" to "${s.aircraftModels}",
                "Distance (nm)" to "%,.0f".format(s.totals.distance),
            ))
        }
        val custom = fields.filter { it.str("stats_function") != "none" && s.totals.custom.containsKey(it.str("uuid")) }
        if (custom.isNotEmpty()) Section("Custom fields") {
            Tiles(custom.map { f ->
                val v = s.totals.custom[f.str("uuid")] ?: 0.0
                f.str("name") to if (f.str("type") == "duration") formatTime(v.toInt(), tf, true) else "%,.0f".format(v)
            })
        }
    }
}

/** A totals table: one row per bucket, the logbook's time columns. */
@Composable
private fun TotalsTable(rows: List<Pair<String, Totals>>, header: String, onRowClick: ((String) -> Unit)? = null, bold: (String) -> Boolean = { false }) {
    val tf = Store.timeFormat
    val n: (String) -> String = { Store.fieldName(it) }
    val cols: List<Triple<String, Dp, (Totals) -> String>> = listOf(
        Triple(n("total"), 64.dp, { t: Totals -> formatTime(t.time.getValue("total_time"), tf) }),
        Triple(n("se"), 58.dp, { formatTime(it.time.getValue("se_time"), tf) }), Triple(n("me"), 58.dp, { formatTime(it.time.getValue("me_time"), tf) }),
        Triple(n("mcc"), 58.dp, { formatTime(it.time.getValue("mcc_time"), tf) }), Triple(n("night"), 58.dp, { formatTime(it.time.getValue("night_time"), tf) }),
        Triple(n("ifr"), 58.dp, { formatTime(it.time.getValue("ifr_time"), tf) }), Triple(n("pic"), 58.dp, { formatTime(it.time.getValue("pic_time"), tf) }),
        Triple(n("cop"), 58.dp, { formatTime(it.time.getValue("co_pilot_time"), tf) }), Triple(n("dual"), 58.dp, { formatTime(it.time.getValue("dual_time"), tf) }),
        Triple(n("instr"), 58.dp, { formatTime(it.time.getValue("instructor_time"), tf) }), Triple(n("cc"), 58.dp, { formatTime(it.time.getValue("cc_time"), tf) }),
        Triple(n("sim_time"), 58.dp, { formatTime(it.sim, tf) }),
        Triple(n("landings"), 70.dp, { if (it.landDay + it.landNight == 0) "" else "${it.landDay}/${it.landNight}" }),
        Triple("Distance", 70.dp, { if (it.distance == 0.0) "" else "%,.0f".format(it.distance) }),
    )
    val h = rememberScrollState()
    Column(Modifier.horizontalScroll(h)) {
        Row(Modifier.background(MaterialTheme.colorScheme.surfaceVariant).padding(vertical = 6.dp)) {
            Text(header, Modifier.width(110.dp).padding(horizontal = 6.dp), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            cols.forEach { (t, w, _) -> Text(t, Modifier.width(w), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1) }
        }
        rows.forEach { (label, t) ->
            Row(Modifier.then(if (onRowClick != null) Modifier.clickable { onRowClick(label) } else Modifier).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.width(110.dp).padding(horizontal = 6.dp), fontSize = 12.sp, fontWeight = if (bold(label)) FontWeight.SemiBold else null, maxLines = 1)
                cols.forEach { (_, w, v) -> Text(v(t), Modifier.width(w), textAlign = TextAlign.Center, fontSize = 12.sp, fontWeight = if (bold(label)) FontWeight.SemiBold else null) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
fun StatsByYearScreen() {
    val flights by Store.flights.collectAsState()
    val fields by Store.customFields.collectAsState()
    var open by remember { mutableStateOf(setOf(LocalDate.now().year.toString())) }
    val months = remember(flights, fields) { totalsByMonth(flights, fields) }
    val years = months.groupBy { it.first.take(4) }
    val rows = buildList {
        years.forEach { (year, ms) ->
            val sum = Totals(year)
            flights.filter { it.str("date").startsWith(year) }.forEach { sum.add(it, fields) }
            add(year to sum)
            if (year in open) ms.forEach { (k, t) ->
                add("   " + Month.of(k.takeLast(2).toInt()).getDisplayName(TextStyle.SHORT, Locale.getDefault()) to t)
            }
        }
    }
    Page("Stats by year", scroll = false) {
        Column(Modifier.padding(12.dp)) {
            Text("Tap a year to show its months.", style = MaterialTheme.typography.bodySmall)
            TotalsTable(rows, "Year", onRowClick = { y -> if (y.length == 4) open = if (y in open) open - y else open + y }, bold = { it.length == 4 })
        }
    }
}

@Composable
fun StatsByTypeScreen() = ByAircraft(false)

@Composable
fun StatsByCategoryScreen() = ByAircraft(true)

@Composable
private fun ByAircraft(byCategory: Boolean) {
    val (flights, filters) = rememberFilteredFlights()
    val models by Store.models.collectAsState()
    val aircrafts by Store.aircrafts.collectAsState()
    val fields by Store.customFields.collectAsState()
    val rows = remember(flights, models, aircrafts, fields, byCategory) {
        totalsByAircraft(flights, byCategory, models, aircrafts, fields).map { it.key to it }
    }
    Page(if (byCategory) "Stats by category" else "Stats by type") {
        filters()
        TotalsTable(rows, if (byCategory) "Category" else "Type")
    }
}
