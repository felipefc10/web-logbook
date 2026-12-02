package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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

/**
 * Upstream's Filters panel (map and stats): a quick date range or start and end dates, registrations,
 * types, categories, tags, departures and arrivals, the last three matching any or all of the chosen values.
 */
@Composable
fun rememberFilteredFlights(default: String = "All Time"): Pair<List<JsonObject>, @Composable () -> Unit> {
    val flights by Store.flights.collectAsState()
    val models by Store.models.collectAsState()
    val aircrafts by Store.aircrafts.collectAsState()
    val ranges = remember { quickRanges() }
    val start = ranges.firstOrNull { it.first.startsWith(default) } ?: ranges.last()
    var range by remember { mutableStateOf(start.first) }
    var f by remember { mutableStateOf(StatsFilter(start.second, start.third)) }
    var more by remember { mutableStateOf(false) }
    val shown = remember(flights, f, models, aircrafts) { filterStats(flights, f, models, aircrafts) }
    /** The distinct comma-separated values [get] reads from [from] (the flights by default), sorted. */
    fun values(from: List<JsonObject> = flights, get: (JsonObject) -> String) =
        from.flatMap { get(it).split(',') }.map(String::trim).filter(String::isNotEmpty).distinct().sorted()

    val ui: @Composable () -> Unit = {
        val df = Store.dateFormat
        Section("Filters", action = {
            val label = when {
                more -> "Fewer filters"
                f.count > 0 -> "More filters (${f.count})"
                else -> "More filters"
            }
            TextButton({ more = !more }) { Text(label) }
        }) {
            Select("Quick date range", range, ranges.map { it.first to it.first } + ("" to "Custom dates"), { v ->
                range = v
                ranges.firstOrNull { it.first == v }?.let { (_, from, to) -> f = f.copy(from = from, to = to) }
            })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateInput("Start date", f.from.toString(), df, { v -> LocalDate.parse(v).let { f = f.copy(from = it); range = "" } }, Modifier.weight(1f))
                DateInput("End date", f.to.toString(), df, { v -> LocalDate.parse(v).let { f = f.copy(to = it); range = "" } }, Modifier.weight(1f))
            }
            if (more) {
                MultiSelect("Registrations", values { it.str("aircraft.reg_name") }, f.regs) { f = f.copy(regs = it) }
                MultiSelect("Types", (values { it.str("aircraft.model") } + values { it.str("sim.type") }).distinct().sorted(), f.types) { f = f.copy(types = it) }
                MultiSelect("Categories", values(models + aircrafts) { it.str("category") }, f.categories) { f = f.copy(categories = it) }
                MultiSelect("Tags", values { it.str("tags") }, f.tags, f.tagsAll, { f = f.copy(tagsAll = it) }) { f = f.copy(tags = it) }
                MultiSelect("Departures", values { it.str("departure.place") }, f.departures, f.departuresAll, { f = f.copy(departuresAll = it) }) { f = f.copy(departures = it) }
                MultiSelect("Arrivals", values { it.str("arrival.place") }, f.arrivals, f.arrivalsAll, { f = f.copy(arrivalsAll = it) }) { f = f.copy(arrivals = it) }
            }
        }
    }
    return shown to ui
}

/**
 * Several values picked from a list (with a search box when it is long). [all] and [onAll], when given,
 * add upstream's "match all" switch: every chosen value must be on the flight instead of any.
 */
@Composable
fun MultiSelect(
    label: String,
    options: List<String>,
    chosen: Set<String>,
    all: Boolean? = null,
    onAll: ((Boolean) -> Unit)? = null,
    onChange: (Set<String>) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = if (chosen.isEmpty()) "All" else chosen.sorted().joinToString(", "),
        onValueChange = {},
        readOnly = true,
        singleLine = true,
        label = { Text(label + if (all == true && chosen.size > 1) " (all)" else "") },
        trailingIcon = { TextButton({ open = true }) { Text("Choose") } },
        modifier = Modifier.fillMaxWidth(),
    )
    if (!open) return
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(chosen) }
    var matchAll by remember { mutableStateOf(all == true) }
    fun toggle(o: String) { picked = if (o in picked) picked - o else picked + o }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (options.size > 8) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search") }, singleLine = true)
                if (onAll != null) SwitchRow("Match all chosen (not any)", matchAll, { matchAll = it })
                val list = options.filter { it.contains(query, ignoreCase = true) }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(list) { o ->
                        Row(Modifier.fillMaxWidth().clickable { toggle(o) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(o in picked, { toggle(o) })
                            Text(o)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onChange(picked); onAll?.invoke(matchAll); open = false }) { Text("OK") } },
        dismissButton = { TextButton({ onChange(emptySet()); onAll?.invoke(false); open = false }) { Text("Clear") } },
    )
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
fun Tiles(items: List<Pair<String, String>>, columns: Int? = null) {
    val cols = columns ?: if (LocalConfiguration.current.screenWidthDp >= 600) 4 else 2
    items.chunked(cols).forEach { row ->
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (t, v) -> Tile(t, v, Modifier.weight(1f)) }
            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** Country of each visited airport, loaded once per screen from the engine. */
@Composable
fun rememberCountries(): Map<String, String> {
    var countries by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) {
        runCatching {
            countries = Store.api().get("/api/airport/visited-list").list.filterIsInstance<JsonObject>().associate { it.str("icao") to it.str("country") }
        }
    }
    return countries
}

@Composable
fun StatsDashboardScreen() {
    val (flights, filters) = rememberFilteredFlights()
    val fields by Store.customFields.collectAsState()
    val countries = rememberCountries()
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
