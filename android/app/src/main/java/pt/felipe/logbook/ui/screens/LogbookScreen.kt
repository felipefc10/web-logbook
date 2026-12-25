package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.FilterListOff
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.data.FlightIssue
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.data.checkLogbook
import pt.felipe.logbook.data.customFieldsOf
import pt.felipe.logbook.data.formatDate
import pt.felipe.logbook.data.formatTime
import pt.felipe.logbook.engine.arr
import pt.felipe.logbook.engine.bool
import pt.felipe.logbook.engine.double
import pt.felipe.logbook.engine.int
import pt.felipe.logbook.engine.jsonOf
import pt.felipe.logbook.engine.str
import pt.felipe.logbook.engine.toJson
import pt.felipe.logbook.engine.with
import pt.felipe.logbook.ui.DateInput
import pt.felipe.logbook.ui.LocalNav
import pt.felipe.logbook.ui.NumberInput
import pt.felipe.logbook.ui.Page
import pt.felipe.logbook.ui.TextInput
import pt.felipe.logbook.ui.TimeInput
import pt.felipe.logbook.ui.act
import pt.felipe.logbook.ui.openFile

/** How a column is filtered, as in the web logbook's filter panel. */
enum class Kind { TEXT, DATE, TIME, NUMBER, YES_NO, TAGS }

/** One logbook column: header, group, width, cell text, and how it totals. */
class Col(
    val field: String,
    val header: String,
    val group: String,
    val width: Dp,
    val value: (JsonObject) -> String,
    val minutes: ((JsonObject) -> Int)? = null, // summed as time
    val count: ((JsonObject) -> Int)? = null,   // summed as a number
    val align: TextAlign = TextAlign.Center,
    kind: Kind? = null,
) {
    val kind: Kind = kind ?: when { minutes != null -> Kind.TIME; count != null -> Kind.NUMBER; else -> Kind.TEXT }
}

/**
 * One filter, like the web logbook's: [op] is "contains", ">=", "<=" or "equals"; "in" (fork,
 * Excel-style) keeps the cells whose text is one of the [VALUE_SEP]-separated values, and "uuids"
 * keeps the listed flights.
 */
data class LogFilter(val field: String, val op: String, val value: String) {
    val values: List<String> get() = value.split(VALUE_SEP)
}

const val VALUE_SEP = '\u001F'
const val BLANK = "(Blanks)"

/** The cell as the table shows it, or [BLANK]: what the Excel-style filter lists and matches. */
fun cellText(c: Col, f: JsonObject): String = c.value(f).replace(Regex("\\s+"), " ").trim().ifEmpty { BLANK }

/**
 * How a column's cells sort: times and numbers as numbers, dates as dates, the rest as text. Flights
 * on the same day go by departure time, as upstream's dateWithDepartureTimeComparator.
 */
private fun sortKey(c: Col, f: JsonObject): Comparable<*> = when (c.kind) {
    Kind.TIME -> c.minutes?.invoke(f) ?: 0
    Kind.NUMBER -> c.count?.invoke(f)?.toDouble() ?: c.value(f).toDoubleOrNull() ?: 0.0
    Kind.DATE -> "${f.str("date")} ${f.str("departure.time")}"
    else -> c.value(f).lowercase()
}

@Suppress("UNCHECKED_CAST")
private fun compareKeys(a: Comparable<*>, b: Comparable<*>) = (a as Comparable<Any>).compareTo(b)

/** The distinct cells of a column over [flights], with how many flights hold each, blanks last. */
fun distinctValues(c: Col, flights: List<JsonObject>): List<Pair<String, Int>> {
    val first = LinkedHashMap<String, JsonObject>()
    val counts = HashMap<String, Int>()
    flights.forEach { f -> val t = cellText(c, f); first.putIfAbsent(t, f); counts[t] = (counts[t] ?: 0) + 1 }
    return first.entries.sortedWith { a, b ->
        when {
            a.key == BLANK -> 1
            b.key == BLANK -> -1
            else -> compareKeys(sortKey(c, a.value), sortKey(c, b.value))
        }
    }.map { it.key to counts.getValue(it.key) }
}

/** The flights sorted on a column, as Excel's A to Z / Z to A. */
fun sortFlights(flights: List<JsonObject>, c: Col, ascending: Boolean): List<JsonObject> {
    val sorted = flights.sortedWith { a, b -> compareKeys(sortKey(c, a), sortKey(c, b)) }
    return if (ascending) sorted else sorted.reversed()
}

/** A year or month of Excel's date tree, with the day values under it and their total count. */
data class DateGroup(val key: String, val label: String, val values: List<Pair<String, Int>>, val months: List<DateGroup> = emptyList()) {
    val count get() = values.sumOf { it.second }
}

/**
 * Excel's date tree: the values of a date column (from [distinctValues], same order) under their
 * year and month; [iso] gives each value's YYYY-MM-DD date. Blanks stay apart, returned second.
 */
fun groupDates(values: List<Pair<String, Int>>, iso: Map<String, String>): Pair<List<DateGroup>, List<Pair<String, Int>>> {
    val (dated, blanks) = values.partition { (iso[it.first]?.length ?: 0) >= 7 }
    val years = dated.groupBy { iso.getValue(it.first).take(4) }.map { (y, ys) ->
        val months = ys.groupBy { iso.getValue(it.first).substring(5, 7) }.map { (m, ms) ->
            val name = java.time.Month.of(m.toInt()).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
            DateGroup("$y-$m", name, ms)
        }
        DateGroup(y, y, ys, months)
    }
    return years to blanks
}

/**
 * The flights every filter accepts (the web logbook's XDataGrid rules): text contains, dates and times
 * between min and max, yes/no columns set or not, and every chosen tag present. A filter on a column
 * that is not shown is ignored.
 */
fun applyFilters(flights: List<JsonObject>, cols: List<Col>, filters: List<LogFilter>): List<JsonObject> {
    if (filters.isEmpty()) return flights
    val byField = cols.associateBy { it.field }
    return flights.filter { f ->
        filters.all { flt ->
            if (flt.op == "uuids") return@all f.str("uuid") in flt.values
            val c = byField[flt.field] ?: return@all true
            if (flt.op == "in") return@all cellText(c, f) in flt.values
            when (c.kind) {
                Kind.TEXT -> c.value(f).contains(flt.value, ignoreCase = true)
                Kind.DATE -> f.str("date").let { d -> d.isNotEmpty() && if (flt.op == ">=") d >= flt.value else d <= flt.value }
                Kind.TIME, Kind.NUMBER -> {
                    val v = flt.value.toDoubleOrNull() ?: return@all true
                    // Numbers as shown (1.5 stays 1.5, an empty cell is 0); times in minutes.
                    val rv = c.minutes?.invoke(f)?.toDouble() ?: c.value(f).toDoubleOrNull() ?: 0.0
                    if (flt.op == ">=") rv >= v else rv <= v
                }
                Kind.YES_NO -> c.value(f).isNotEmpty() == (flt.value == "true")
                Kind.TAGS -> splitTags(c.value(f)).containsAll(splitTags(flt.value))
            }
        }
    }
}

fun splitTags(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

/** Filters kept between visits, one per line: field, operator and value separated by tabs. */
internal fun encodeFilters(list: List<LogFilter>) = list.joinToString("\n") { "${it.field}\t${it.op}\t${it.value}" }
internal fun decodeFilters(s: String) = s.lines().mapNotNull { l ->
    l.split('\t', limit = 3).takeIf { it.size == 3 }?.let { LogFilter(it[0], it[1], it[2]) }
}

/** The web logbook's columns, in its default order or the owner's saved order. */
fun logbookColumns(ordered: Boolean = true): List<Col> {
    val n: (String) -> String = { Store.fieldName(it) }
    val tf = Store.timeFormat
    val df = Store.dateFormat
    val fields = Store.customFields.value
    fun time(key: String, header: String, group: String, w: Dp = 56.dp, get: (JsonObject) -> Int = { it.int("time.$key") }) =
        Col(key, header, group, w, { formatTime(get(it), tf) }, minutes = get)
    fun custom(category: String, group: String = category): List<Col> = fields.filter { it.str("category") == category }.map { f ->
        val id = f.str("uuid")
        val type = f.str("type")
        val v: (JsonObject) -> String = { customFieldsOf(it).str(id) }
        when (type) {
            "duration" -> Col("custom_fields.$id", f.str("name"), group, 70.dp, { formatTime(v(it).toIntOrNull() ?: 0, tf) }, minutes = { v(it).toIntOrNull() ?: 0 })
            "number" -> Col("custom_fields.$id", f.str("name"), group, 70.dp, v, count = { v(it).toDoubleOrNull()?.toInt() ?: 0 })
            else -> Col("custom_fields.$id", f.str("name"), group, 100.dp, v)
        }
    }
    val dep = n("departure"); val arrG = n("arrival"); val ac = n("aircraft"); val spt = n("spt")
    val land = n("landings"); val oct = n("oct"); val pft = n("pft"); val fstd = n("fstd")
    val standard = setOf(dep, arrG, ac, spt, n("mcc"), n("total"), land, oct, pft, fstd, "Custom", n("remarks"))
    val userCategories = fields.map { it.str("category") }.distinct().filter { it !in standard }
    val cols = buildList {
        add(Col("record_number", "#", "", 36.dp, { it.int("record_number").toString() }, kind = Kind.NUMBER))
        add(Col("date", n("date"), "", 86.dp, { formatDate(it.str("date"), df) }, kind = Kind.DATE))
        add(Col("departure_place", n("dep_place"), dep, 56.dp, { it.str("departure.place") }))
        add(Col("departure_time", n("dep_time"), dep, 50.dp, { it.str("departure.time") }))
        addAll(custom(dep))
        add(Col("arrival_place", n("arr_place"), arrG, 56.dp, { it.str("arrival.place") }))
        add(Col("arrival_time", n("arr_time"), arrG, 50.dp, { it.str("arrival.time") }))
        addAll(custom(arrG))
        add(Col("aircraft_model", n("model"), ac, 66.dp, { it.str("aircraft.model") }))
        add(Col("aircraft_reg", n("reg"), ac, 72.dp, { it.str("aircraft.reg_name") }))
        addAll(custom(ac))
        add(time("se_time", n("se"), spt))
        // ME time shows only when it is not MCC time, as in the web logbook.
        add(time("me_time", n("me"), spt) { if (it.int("time.mcc_time") != 0) 0 else it.int("time.me_time") })
        addAll(custom(spt))
        // Fork: cross-country time, its own column before MCC, when Settings asks for it.
        if (Store.settings.value.bool("show_cc_time")) add(time("cc_time", "XC", "XC"))
        add(time("mcc_time", n("mcc"), n("mcc"))); addAll(custom(n("mcc")))
        add(time("total_time", n("total"), n("total")))
        addAll(custom(n("total")))
        add(Col("pic_name", n("pic_name"), "", 130.dp, { it.str("pic_name") }, align = TextAlign.Start))
        add(Col("landings_day", n("land_day"), land, 50.dp, { it.int("landings.day").takeIf { v -> v != 0 }?.toString() ?: "" }, count = { it.int("landings.day") }))
        add(Col("landings_night", n("land_night"), land, 50.dp, { it.int("landings.night").takeIf { v -> v != 0 }?.toString() ?: "" }, count = { it.int("landings.night") }))
        addAll(custom(land))
        add(time("night_time", n("night"), oct)); add(time("ifr_time", n("ifr"), oct)); addAll(custom(oct))
        add(time("pic_time", n("pic"), pft)); add(time("co_pilot_time", n("cop"), pft))
        add(time("dual_time", n("dual"), pft)); add(time("instructor_time", n("instr"), pft)); addAll(custom(pft))
        add(Col("sim_type", n("sim_type"), fstd, 56.dp, { it.str("sim.type") }))
        add(time("sim_time", n("sim_time"), fstd) { it.int("sim.time") }); addAll(custom(fstd))
        addAll(custom("Custom"))
        userCategories.forEach { addAll(custom(it)) }
        add(Col("remarks", n("remarks"), "", 200.dp, { it.str("remarks") }, align = TextAlign.Start))
        addAll(custom(n("remarks")))
        add(Col("has_track", "⌖", "", 26.dp, { if (it.int("has_track") > 0) "⌖" else "" }, kind = Kind.YES_NO))
        add(Col("has_attachment", "📎", "", 26.dp, { if (it.int("attachments_count") > 0) "📎" else "" }, kind = Kind.YES_NO))
        add(Col("tags", n("tags"), "", 100.dp, { it.str("tags") }, align = TextAlign.Start, kind = Kind.TAGS))
    }
    if (!ordered) return cols
    val s = Store.settings.value
    return visibleColumns(cols, s.arr("logbook_profile.table_columns").map { it.str("") }, s.arr("logbook_profile.table_hidden_columns").map { it.str("") })
}

/**
 * The saved order first; a column it does not list (one added later, like XC) and that is not
 * hidden goes right after the column before it in the default order. The web logbook's
 * util/columnOrder.js does the same.
 */
fun visibleColumns(all: List<Col>, order: List<String>, hidden: List<String>): List<Col> {
    val byField = all.associateBy { it.field }
    val hide = hidden.toSet()
    val result = order.filter { it in byField && it !in hide }.distinct().toMutableList()
    all.forEachIndexed { i, c ->
        if (c.field in result || c.field in hide) return@forEachIndexed
        var anchor = -1
        var j = i - 1
        while (j >= 0 && anchor < 0) { anchor = result.indexOf(all[j].field); j-- }
        result.add(anchor + 1, c.field)
    }
    return result.map { byField.getValue(it) }
}

fun searchText(f: JsonObject): String = listOf(
    f.str("date"), f.str("departure.place"), f.str("arrival.place"), f.str("aircraft.model"),
    f.str("aircraft.reg_name"), f.str("pic_name"), f.str("remarks"), f.str("tags"), f.str("sim.type"),
).joinToString(" ")

/** The filters that apply to [cols]: the flight list ("Show only these") and those on shown columns. */
fun activeFilters(filters: List<LogFilter>, cols: List<Col>) = filters.count { flt -> flt.op == "uuids" || cols.any { it.field == flt.field } }

@OptIn(ExperimentalFoundationApi::class) // combinedClickable (long press)
@Composable
fun LogbookScreen() {
    val nav = LocalNav.current
    val flights by Store.flights.collectAsState()
    val settings by Store.settings.collectAsState()
    val fields by Store.customFields.collectAsState()
    val prefs = LocalContext.current.getSharedPreferences("ui", 0)
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filters by remember { mutableStateOf(decodeFilters(prefs.getString("logbook_filters", "") ?: "")) }
    var filtering by remember { mutableStateOf(false) }
    var excelFor by remember { mutableStateOf<Col?>(null) }
    var sortBy by rememberSaveable { mutableStateOf<Pair<String, Boolean>?>(null) } // field, ascending
    var menu by remember { mutableStateOf(false) }
    var choosingColumns by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var showIssues by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf<Pair<String, String>?>(null) } // uuid, field of a held cell
    fun setFilters(list: List<LogFilter>) { filters = list; prefs.edit().putString("logbook_filters", encodeFilters(list)).apply() }
    val cols = remember(settings, fields) { logbookColumns() }
    val found = remember(flights, query) { if (query.isBlank()) flights else flights.filter { searchText(it).contains(query, ignoreCase = true) } }
    val shown = remember(found, filters, cols, sortBy) {
        val kept = applyFilters(found, cols, filters)
        val by = sortBy?.let { (field, asc) -> cols.firstOrNull { it.field == field }?.let { it to asc } }
        if (by == null) kept else sortFlights(kept, by.first, by.second)
    }
    val tf = Store.timeFormat
    val issues = remember(flights, tf) { checkLogbook(flights) { formatTime(it, tf, formatZero = true) } }
    val h = rememberScrollState()

    Page(
        "Logbook",
        scroll = false,
        actions = {
            IconButton({ searching = !searching; if (!searching) query = "" }) {
                Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, "Search")
            }
            IconButton({ filtering = true }) {
                // Only filters on shown columns apply, so only those are counted.
                val active = activeFilters(filters, cols)
                BadgedBox({ if (active > 0) Badge { Text("$active") } }) { Icon(Icons.Outlined.FilterList, "Filters") }
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Columns") }, { menu = false; choosingColumns = true },
                        leadingIcon = { Icon(Icons.Outlined.ViewColumn, null) })
                    DropdownMenuItem({ Text("Export PDF") }, { menu = false; exporting = true },
                        leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, null) })
                }
            }
        },
        fab = { FloatingActionButton({ nav.go("flight/new") }) { Icon(Icons.Outlined.Add, "New flight record") } },
    ) {
        if (searching) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(8.dp),
            placeholder = { Text("Search date, place, aircraft, remarks…") }, singleLine = true)
        // Stays while "Show only" is on, so the list can be put back even once every flight is fixed.
        val onlyThese = filters.any { it.op == "uuids" }
        if (issues.isNotEmpty() || onlyThese) ChecksBanner(issues.size, onlyThese, onDetails = { showIssues = true }) {
            val others = filters.filterNot { it.op == "uuids" }
            setFilters(if (it) others + LogFilter("uuid", "uuids", issues.joinToString("$VALUE_SEP") { (f, _) -> f.str("uuid") }) else others)
        }
        Column(Modifier.fillMaxSize().horizontalScroll(h)) {
            HeaderRows(cols, filtered = filters.filter { it.op == "in" }.map { it.field }.toSet(), sortBy) { excelFor = it }
            LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.str("uuid") }) { f ->
                    val uuid = f.str("uuid")
                    Row(Modifier.height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                        cols.forEach { c ->
                            // Tap opens the flight; press and hold offers to filter by this cell's value.
                            Box(Modifier.fillMaxHeight().combinedClickable(
                                onClick = { nav.go("flight/$uuid") },
                                onLongClick = { pressed = uuid to c.field },
                            ), contentAlignment = Alignment.Center) {
                                Cell(c.value(f), c.width, c.align, primary = c.field == "date")
                                if (pressed == uuid to c.field) CellFilterMenu(c, cellText(c, f), filters, ::setFilters) { pressed = null }
                            }
                        }
                    }
                    HorizontalDivider(Modifier.width(cols.sumOf { it.width.value.toDouble() }.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            TotalsRow(cols, shown)
        }
    }
    if (filtering) FilterSheet(cols, flights, filters, ::setFilters) { filtering = false }
    excelFor?.let { c ->
        // As in Excel, the list holds only the values of the flights the other filters keep.
        val others = filters.filterNot { it.field == c.field && it.op == "in" }
        ExcelFilterDialog(
            c, values = remember(c, found, others, cols) { distinctValues(c, applyFilters(found, cols, others)) },
            iso = remember(c, found) { if (c.kind == Kind.DATE) found.associate { cellText(c, it) to it.str("date") } else emptyMap() },
            current = filters.firstOrNull { it.field == c.field && it.op == "in" }?.values,
            sort = sortBy?.takeIf { it.first == c.field }?.second,
            onSort = { asc -> sortBy = asc?.let { c.field to it } },
            onApply = { chosen -> setFilters(if (chosen == null) others else others + LogFilter(c.field, "in", chosen.joinToString("$VALUE_SEP"))) },
            onClose = { excelFor = null },
        )
    }
    if (choosingColumns) ColumnsDialog { choosingColumns = false }
    if (exporting) ExportDialog(shown.map { it.str("uuid") }, flights.size, prefs) { exporting = false }
    if (showIssues) IssuesDialog(issues, onOpen = { showIssues = false; nav.go("flight/$it") }) { showIssues = false }
}

/**
 * The menu of a held cell: keep only the flights with this value in the column (as ticking just
 * that value in the column's filter).
 */
@Composable
private fun CellFilterMenu(c: Col, value: String, filters: List<LogFilter>, setFilters: (List<LogFilter>) -> Unit, onClose: () -> Unit) {
    DropdownMenu(true, onClose) {
        DropdownMenuItem(
            { Column { Text("Filter by \"$value\""); Text(c.header, style = MaterialTheme.typography.bodySmall) } },
            {
                setFilters(filters.filterNot { it.field == c.field && it.op == "in" } + LogFilter(c.field, "in", value))
                onClose()
            },
            leadingIcon = { Icon(Icons.Outlined.FilterAlt, null) },
        )
    }
}

/** The warning above the table when some flights' times don't add up. */
@Composable
private fun ChecksBanner(count: Int, onlyThese: Boolean, onDetails: () -> Unit, onOnlyThese: (Boolean) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.WarningAmber, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Text(when (count) { 0 -> "Every flight's times add up."; 1 -> "1 flight has times that don't add up."; else -> "$count flights have times that don't add up." },
                Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer)
            if (count > 0) TextButton(onDetails) { Text("Details") }
            TextButton({ onOnlyThese(!onlyThese) }) { Text(if (onlyThese) "Show all" else "Show only") }
        }
    }
}

@Composable
private fun IssuesDialog(issues: List<Pair<JsonObject, List<FlightIssue>>>, onOpen: (String) -> Unit, onClose: () -> Unit) {
    val df = Store.dateFormat
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Times that don't add up") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(issues, key = { it.first.str("uuid") }) { (f, list) ->
                    Column(Modifier.fillMaxWidth().clickable { onOpen(f.str("uuid")) }) {
                        Text("${formatDate(f.str("date"), df)}  ${f.str("departure.place")} → ${f.str("arrival.place")}  ${f.str("aircraft.reg_name")}",
                            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                        list.forEach { Text("• ${it.message}", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
    )
}

/**
 * Excel's column filter: sort, search, "(Select all)" and the column's values with their counts.
 * OK with everything ticked clears the filter; a search narrows it to the ticked matching values.
 */
@Composable
private fun ExcelFilterDialog(
    c: Col, values: List<Pair<String, Int>>, iso: Map<String, String>, current: List<String>?, sort: Boolean?,
    onSort: (Boolean?) -> Unit, onApply: (List<String>?) -> Unit, onClose: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(current?.toSet() ?: values.map { it.first }.toSet()) }
    val visible = if (search.isBlank()) values else values.filter { it.first.contains(search, ignoreCase = true) }
    val allOn = visible.isNotEmpty() && visible.all { it.first in selected }
    val someOn = visible.any { it.first in selected }
    val chosen = visible.map { it.first }.filter { it in selected }
    val label = when (c.field) { "has_track" -> "Track"; "has_attachment" -> "Attachments"; "record_number" -> "Record #"; else -> c.header }
    val tree = if (c.kind == Kind.DATE && search.isBlank()) groupDates(values, iso) else null
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    @Composable fun ValueRow(value: Pair<String, Int>, depth: Int) {
        val (v, n) = value
        Row(Modifier.fillMaxWidth().clickable { selected = if (v in selected) selected - v else selected + v }
            .padding(start = (depth * 20 + if (depth > 0) 32 else 0).dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(v in selected, null)
            Text(v, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$n", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
    }
    @Composable fun GroupRow(g: DateGroup, depth: Int) {
        val all = g.values.map { it.first }
        val on = all.all { it in selected }
        val open = g.key in expanded
        val state = when {
            on -> ToggleableState.On
            all.any { it in selected } -> ToggleableState.Indeterminate
            else -> ToggleableState.Off
        }
        Row(Modifier.fillMaxWidth().clickable { selected = if (on) selected - all.toSet() else selected + all }
            .padding(start = (depth * 20).dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ expanded = if (open) expanded - g.key else expanded + g.key }, Modifier.size(32.dp)) {
                Icon(if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                    if (open) "Collapse ${g.label}" else "Expand ${g.label}")
            }
            TriStateCheckbox(state, null)
            Text(g.label, Modifier.weight(1f))
            Text("${g.count}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(sort == true, { onSort(if (sort == true) null else true) }, { Text("Sort A → Z") },
                        leadingIcon = { Icon(Icons.Outlined.ArrowUpward, null, Modifier.size(16.dp)) })
                    FilterChip(sort == false, { onSort(if (sort == false) null else false) }, { Text("Z → A") },
                        leadingIcon = { Icon(Icons.Outlined.ArrowDownward, null, Modifier.size(16.dp)) })
                }
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search") }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    item {
                        Row(Modifier.fillMaxWidth().clickable {
                            selected = if (allOn) selected - visible.map { it.first }.toSet() else selected + visible.map { it.first }
                        }, verticalAlignment = Alignment.CenterVertically) {
                            TriStateCheckbox(if (allOn) ToggleableState.On else if (someOn) ToggleableState.Indeterminate else ToggleableState.Off, null)
                            Text(if (search.isBlank()) "(Select all)" else "(Select all search results)")
                        }
                    }
                    // Dates list as Excel's tree (year, month, day) unless a search narrows them.
                    if (tree != null) {
                        tree.first.forEach { y ->
                            item(key = y.key) { GroupRow(y, 0) }
                            if (y.key in expanded) y.months.forEach { m ->
                                item(key = m.key) { GroupRow(m, 1) }
                                if (m.key in expanded) items(m.values, key = { it.first }) { ValueRow(it, 2) }
                            }
                        }
                        items(tree.second, key = { it.first }) { ValueRow(it, 0) }
                    } else items(visible, key = { it.first }) { ValueRow(it, 0) }
                }
            }
        },
        confirmButton = {
            TextButton({ onApply(if (search.isBlank() && chosen.size == values.size) null else chosen); onClose() },
                enabled = chosen.isNotEmpty()) { Text("OK") }
        },
        dismissButton = {
            Row {
                TextButton({ onApply(null); onClose() }, enabled = current != null) { Text("Clear") }
                TextButton(onClose) { Text("Cancel") }
            }
        },
    )
}

/** Show or hide logbook columns; saved to the same layout as Settings → Fields & Layout. */
@Composable
private fun ColumnsDialog(onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val stored by Store.settings.collectAsState()
    val all = remember(stored) { logbookColumns(ordered = false) }
    var hidden by remember { mutableStateOf(stored.arr("logbook_profile.table_hidden_columns").map { it.str("") }.toSet()) }
    fun label(c: Col) = when (c.field) { "record_number" -> "Record #"; "has_track" -> "Track"; "has_attachment" -> "Attachment"; else -> c.header }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Columns") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(all, key = { it.field }) { c ->
                    Row(Modifier.fillMaxWidth().clickable { hidden = if (c.field in hidden) hidden - c.field else hidden + c.field },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(c.field !in hidden, null)
                        Column(Modifier.weight(1f)) {
                            Text(label(c), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (c.group.isNotEmpty()) Text(c.group, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                scope.act("Columns saved") {
                    val s = Store.settings.value
                    // A column shown again keeps its place: visibleColumns slots it in beside its neighbours.
                    val order = s.arr("logbook_profile.table_columns").map { it.str("") }.filter { it !in hidden }
                    Store.api().put("/api/settings/profile", s.with("logbook_profile.table_columns", toJson(order))
                        .with("logbook_profile.table_hidden_columns", toJson(hidden.toList())))
                    Store.refresh()
                }
                onClose()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** The PDF export, of every flight or only those the table shows (search and filters). */
@Composable
private fun ExportDialog(shownIds: List<String>, total: Int, prefs: android.content.SharedPreferences, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val filtered = shownIds.isNotEmpty() && shownIds.size < total
    var format by remember { mutableStateOf("A4") }
    var onlyShown by remember { mutableStateOf(filtered) }
    var carry by remember { mutableStateOf(prefs.getBoolean("pdf_carry_totals", true)) }
    var busy by remember { mutableStateOf(false) }
    fun export(share: Boolean) = scope.act {
        busy = true
        val selection = onlyShown && filtered
        try {
            val pdf = if (selection) {
                prefs.edit().putBoolean("pdf_carry_totals", carry).apply()
                Store.api().bytes("/api/export/$format", "POST", jsonOf("uuids" to shownIds, "carry_totals" to carry))
            } else Store.api().bytes("/api/export/$format")
            val name = "logbook-${format.lowercase()}${if (selection) "-selection" else ""}-${pt.felipe.logbook.data.today()}.pdf"
            openFile(ctx, name, pdf, share)
            onClose()
        } finally { busy = false }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Export PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("A4", "A5").forEach { FilterChip(format == it, { format = it }, { Text(it) }) }
                }
                if (filtered) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onlyShown = true }) {
                        RadioButton(onlyShown, null); Text(if (shownIds.size == 1) "Only the flight shown" else "Only the ${shownIds.size} flights shown")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onlyShown = false }) {
                        RadioButton(!onlyShown, null); Text("All $total flights")
                    }
                    if (onlyShown) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { carry = !carry }) {
                        Checkbox(carry, null); Text("Totals start from the earlier flights")
                    }
                } else Text("All $total flights. Filter or search the logbook first to export only some of them.",
                    style = MaterialTheme.typography.bodySmall)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Row {
                TextButton({ export(true) }, enabled = !busy) { Text("Share") }
                TextButton({ export(false) }, enabled = !busy) { Text("Open") }
            }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/**
 * The web logbook's filter panel: a field per shown column, under its group (Departure, Aircraft…).
 * Changes apply at once, and the totals follow the filtered flights.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(cols: List<Col>, flights: List<JsonObject>, filters: List<LogFilter>, onChange: (List<LogFilter>) -> Unit, onClose: () -> Unit) {
    val tf = Store.timeFormat
    val df = Store.dateFormat
    fun get(field: String, op: String) = filters.firstOrNull { it.field == field && it.op == op }?.value ?: ""
    fun set(field: String, op: String, value: String) {
        val others = filters.filterNot { it.field == field && it.op == op }
        onChange(if (value.isEmpty()) others else others + LogFilter(field, op, value))
    }
    // Times (in minutes) and numbers: 0 means no limit.
    fun getInt(field: String, op: String) = get(field, op).toIntOrNull() ?: 0
    fun setInt(field: String, op: String, value: Int) = set(field, op, if (value == 0) "" else "$value")
    val allTags = remember(flights) { flights.flatMap { splitTags(it.str("tags")) }.distinct().sorted() }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Filters", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton({ onChange(emptyList()) }, enabled = filters.isNotEmpty()) {
                    Icon(Icons.Outlined.FilterListOff, null); Spacer(Modifier.width(6.dp)); Text("Clear all")
                }
            }
            var lastGroup: String? = null
            cols.forEach { c ->
                if (c.group != lastGroup) {
                    lastGroup = c.group
                    if (c.group.isNotEmpty()) Text(c.group, style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                }
                val label = when (c.field) { "has_track" -> "Track"; "has_attachment" -> "Attachments"; else -> c.header }
                when (c.kind) {
                    Kind.TEXT -> TextInput(label, get(c.field, "contains"), { set(c.field, "contains", it) })
                    Kind.DATE -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DateInput("$label from", get(c.field, ">="), df, { set(c.field, ">=", it) }, Modifier.weight(1f), clearable = true)
                        DateInput("$label to", get(c.field, "<="), df, { set(c.field, "<=", it) }, Modifier.weight(1f), clearable = true)
                    }
                    Kind.TIME -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimeInput("$label min", getInt(c.field, ">="), { setInt(c.field, ">=", it) }, Modifier.weight(1f), format = tf)
                        TimeInput("$label max", getInt(c.field, "<="), { setInt(c.field, "<=", it) }, Modifier.weight(1f), format = tf)
                    }
                    Kind.NUMBER -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberInput("$label min", getInt(c.field, ">="), { setInt(c.field, ">=", it) }, Modifier.weight(1f))
                        NumberInput("$label max", getInt(c.field, "<="), { setInt(c.field, "<=", it) }, Modifier.weight(1f))
                    }
                    Kind.YES_NO -> {
                        val v = get(c.field, "equals")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f))
                            listOf("" to "Any", "true" to "With", "false" to "Without").forEach { (value, text) ->
                                FilterChip(v == value, { set(c.field, "equals", value) }, { Text(text) })
                            }
                        }
                    }
                    Kind.TAGS -> if (allTags.isNotEmpty()) {
                        val chosen = splitTags(get(c.field, "equals"))
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            allTags.forEach { t ->
                                FilterChip(t in chosen, {
                                    set(c.field, "equals", (if (t in chosen) chosen - t else chosen + t).joinToString(", "))
                                }, { Text(t) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderRows(cols: List<Col>, filtered: Set<String>, sortBy: Pair<String, Boolean>?, onTap: (Col) -> Unit) {
    val bg = MaterialTheme.colorScheme.surfaceVariant
    Column(Modifier.background(bg)) {
        // Group headers (Departure, Arrival, Aircraft…) spanning their columns.
        Row {
            var i = 0
            while (i < cols.size) {
                val g = cols[i].group
                var w = 0.dp
                var j = i
                while (j < cols.size && cols[j].group == g) { w += cols[j].width; j++ }
                Text(g, Modifier.width(w).padding(2.dp), fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.secondary)
                i = j
            }
        }
        // Tap a header for its Excel-style filter and sort; a filtered or sorted column shows a mark.
        Row(Modifier.height(30.dp), verticalAlignment = Alignment.CenterVertically) {
            cols.forEach { c ->
                val on = c.field in filtered
                val sorted = sortBy?.takeIf { it.first == c.field }?.second
                Row(Modifier.width(c.width).fillMaxHeight().clickable { onTap(c) }, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center) {
                    Text(c.header, Modifier.weight(1f, fill = false).padding(horizontal = 2.dp), fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
                        color = if (on || sorted != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    if (on) Icon(Icons.Outlined.FilterAlt, "Filtered", Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                    if (sorted != null) Icon(if (sorted) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward,
                        if (sorted) "Sorted A to Z" else "Sorted Z to A", Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun TotalsRow(cols: List<Col>, flights: List<JsonObject>) {
    val tf = Store.timeFormat
    Row(Modifier.background(MaterialTheme.colorScheme.surfaceVariant).height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        cols.forEachIndexed { i, c ->
            val text = when {
                i == 1 -> "Total"
                c.minutes != null -> formatTime(flights.sumOf(c.minutes), tf)
                c.count != null -> flights.sumOf(c.count).takeIf { it != 0 }?.toString() ?: ""
                else -> ""
            }
            Cell(text, c.width, TextAlign.Center, bold = true)
        }
    }
}

@Composable
private fun Cell(text: String, width: Dp, align: TextAlign, bold: Boolean = false, primary: Boolean = false) {
    Text(
        text, Modifier.width(width).padding(horizontal = 3.dp),
        fontSize = 12.sp, textAlign = align, maxLines = 1, overflow = TextOverflow.Ellipsis,
        fontWeight = if (bold) FontWeight.SemiBold else null,
        color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
    )
}
