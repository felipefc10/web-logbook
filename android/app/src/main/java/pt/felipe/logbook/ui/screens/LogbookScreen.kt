package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.data.customFieldsOf
import pt.felipe.logbook.data.formatDate
import pt.felipe.logbook.data.formatTime
import pt.felipe.logbook.engine.arr
import pt.felipe.logbook.engine.double
import pt.felipe.logbook.engine.int
import pt.felipe.logbook.engine.str
import pt.felipe.logbook.ui.DateInput
import pt.felipe.logbook.ui.LocalNav
import pt.felipe.logbook.ui.NumberInput
import pt.felipe.logbook.ui.Page
import pt.felipe.logbook.ui.TextInput
import pt.felipe.logbook.ui.TimeInput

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

/** One filter, like the web logbook's: [op] is "contains", ">=", "<=" or "equals". */
data class LogFilter(val field: String, val op: String, val value: String)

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
            val c = byField[flt.field] ?: return@all true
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
        add(time("mcc_time", n("mcc"), n("mcc"))); addAll(custom(n("mcc")))
        add(time("total_time", n("total"), n("total"))); addAll(custom(n("total")))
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

/** Upstream's LogbookLayout rule: saved order first, then every other column not hidden. */
fun visibleColumns(all: List<Col>, order: List<String>, hidden: List<String>): List<Col> {
    val byField = all.associateBy { it.field }
    val hide = hidden.toSet()
    val ordered = order.filter { it in byField && it !in hide }.distinct().map { byField.getValue(it) }
    val seen = ordered.map { it.field }.toSet()
    return ordered + all.filter { it.field !in seen && it.field !in hide }
}

fun searchText(f: JsonObject): String = listOf(
    f.str("date"), f.str("departure.place"), f.str("arrival.place"), f.str("aircraft.model"),
    f.str("aircraft.reg_name"), f.str("pic_name"), f.str("remarks"), f.str("tags"), f.str("sim.type"),
).joinToString(" ")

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
    fun setFilters(list: List<LogFilter>) { filters = list; prefs.edit().putString("logbook_filters", encodeFilters(list)).apply() }
    val cols = remember(settings, fields) { logbookColumns() }
    val shown = remember(flights, query, filters, cols) {
        val found = if (query.isBlank()) flights else flights.filter { searchText(it).contains(query, ignoreCase = true) }
        applyFilters(found, cols, filters)
    }
    val h = rememberScrollState()

    Page(
        "Logbook",
        scroll = false,
        actions = {
            IconButton({ searching = !searching; if (!searching) query = "" }) {
                Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, "Search")
            }
            IconButton({ filtering = true }) {
                // Only filters on shown columns apply (and show in the sheet), so only those are counted.
                val active = filters.count { flt -> cols.any { it.field == flt.field } }
                BadgedBox({ if (active > 0) Badge { Text("$active") } }) { Icon(Icons.Outlined.FilterList, "Filters") }
            }
        },
        fab = { FloatingActionButton({ nav.go("flight/new") }) { Icon(Icons.Outlined.Add, "New flight record") } },
    ) {
        if (searching) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(8.dp),
            placeholder = { Text("Search date, place, aircraft, remarks…") }, singleLine = true)
        Column(Modifier.fillMaxSize().horizontalScroll(h)) {
            HeaderRows(cols)
            LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.str("uuid") }) { f ->
                    Row(Modifier.clickable { nav.go("flight/${f.str("uuid")}") }.height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                        cols.forEach { c -> Cell(c.value(f), c.width, c.align, primary = c.field == "date") }
                    }
                    HorizontalDivider(Modifier.width(cols.sumOf { it.width.value.toDouble() }.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            TotalsRow(cols, shown)
        }
    }
    if (filtering) FilterSheet(cols, flights, filters, ::setFilters) { filtering = false }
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
private fun HeaderRows(cols: List<Col>) {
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
        Row(Modifier.height(30.dp), verticalAlignment = Alignment.CenterVertically) {
            cols.forEach { c -> Cell(c.header, c.width, TextAlign.Center, bold = true) }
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
