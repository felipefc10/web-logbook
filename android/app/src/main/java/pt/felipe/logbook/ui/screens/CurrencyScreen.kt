package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import pt.felipe.logbook.data.*
import pt.felipe.logbook.engine.*
import pt.felipe.logbook.ui.*
import java.time.LocalDate

fun currencyMetrics(): List<Pair<String, String>> {
    val n: (String) -> String = { Store.fieldNameF(it) }
    return listOf(
        "time.total_time" to n("total"), "time.se_time" to n("se"), "time.me_time" to n("me"), "time.mcc_time" to n("mcc"),
        "time.night_time" to n("night"), "time.ifr_time" to n("ifr"), "time.pic_time" to n("pic"), "time.co_pilot_time" to n("cop"),
        "time.dual_time" to n("dual"), "time.instructor_time" to n("instr"), "time.cc_time" to n("cc"), "landings.all" to n("landings"),
        "landings.day" to "${n("land_day")} ${n("landings")}", "landings.night" to "${n("land_night")} ${n("landings")}",
        "sim.time" to "${n("fstd")} ${n("sim_time")}",
    )
}

private val UNITS = listOf("days" to "Days", "calendar_months" to "Calendar months", "calendar_years" to "Calendar years", "since" to "Since date", "all_time" to "All time")
private val COMPARISONS = listOf(">=", ">", "=", "<", "<=").map { it to it }

private fun newCurrency() = jsonOf("uuid" to "new", "name" to "New Currency", "metric" to "time.total_time", "target_value" to 0,
    "comparison" to ">=", "time_frame" to mapOf("unit" to "days", "value" to 90), "filters" to "", "aircraft_types" to "", "sub_metrics" to "")

@Composable
fun CurrencyScreen() {
    val scope = rememberCoroutineScope()
    val flights by Store.flights.collectAsState()
    val aircrafts by Store.aircrafts.collectAsState()
    var rules by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var editing by remember { mutableStateOf<JsonObject?>(null) }
    var presets by remember { mutableStateOf(false) }
    suspend fun load() { rules = Store.api().get("/api/currency/list").list.filterIsInstance<JsonObject>() }
    val synced = Store.sync.collectAsState().value.long("applied")
    LaunchedEffect(synced) { scope.act { load() } } // again when sync changed a rule, or saving an old copy would undo it
    val tf = Store.timeFormat
    val metrics = currencyMetrics().toMap()

    Page("Currency", actions = { IconButton({ presets = true }) { Icon(Icons.Outlined.PlaylistAdd, "Add EASA presets") } }, fab = { FloatingActionButton({ editing = newCurrency() }) { Icon(Icons.Outlined.Add, "New currency") } }) {
        if (rules.isEmpty()) Text("No currency rules yet.")
        rules.forEach { rule ->
            val r = remember(rule, flights, aircrafts) { evaluateCurrency(flights, rule, aircrafts) }
            val expiry = remember(rule, flights, aircrafts) { currencyExpiry(flights, rule, aircrafts) }
            val metric = rule.str("metric")
            val target = isTimeMetric(metric, rule.int("target_value"))
            val percent = if (target == 0) 100.0 else (r?.current ?: 0) * 100.0 / target
            val color = when (statusColor(r?.meets == true, percent, rule.str("comparison"))) {
                "success" -> Color(0xFF1F7A1F); "warning" -> Color(0xFFB26A00); else -> MaterialTheme.colorScheme.error
            }
            fun show(m: String, v: Int) = if ("time" in m) formatTime(v, tf, true) else v.toString()
            OutlinedCard(Modifier.fillMaxWidth().clickable { editing = rule }) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(rule.str("name"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text(if (r?.meets == true) "Current" else "Not current", color = color, fontWeight = FontWeight.SemiBold)
                    }
                    Text("${metrics[metric] ?: metric}: ${show(metric, r?.current ?: 0)} ${rule.str("comparison")} ${show(metric, target)}",
                        style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator({ (percent / 100).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = color)
                    r?.subs?.forEach { s ->
                        Text("${metrics[s.metric] ?: s.metric}: ${show(s.metric, s.current)} ${s.comparison} ${show(s.metric, s.target)}",
                            style = MaterialTheme.typography.bodySmall, color = if (s.meets) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
                    }
                    val unit = UNITS.toMap()[rule.str("time_frame.unit")] ?: ""
                    Text(buildString {
                        append(if (rule.str("time_frame.unit") in setOf("since", "all_time")) unit + (if (rule.str("time_frame.unit") == "since") " " + formatDate(rule.str("time_frame.since"), Store.dateFormat) else "")
                        else "Last ${rule.int("time_frame.value")} ${unit.lowercase()}")
                        if (rule.str("filters").isNotBlank()) append(" · ${rule.str("filters")}")
                        if (rule.str("aircraft_types").isNotBlank()) append(" · ${rule.str("aircraft_types")}")
                        expiry?.let { append(if (it.isBefore(LocalDate.now())) " · expired ${formatDate(it.toString(), Store.dateFormat)}" else " · valid until ${formatDate(it.toString(), Store.dateFormat)}") }
                    }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    editing?.let { e -> CurrencyDialog(e, onDismiss = { editing = null }, onSaved = { editing = null; scope.act { load() } }) }
    if (presets) PresetsDialog(onDismiss = { presets = false }, onSaved = { presets = false; scope.act { load() } })
}

/** Fork: adds the EASA Part-FCL aeroplane rules the engine offers in one go, as on the web. */
@Composable
private fun PresetsDialog(onDismiss: () -> Unit, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var presets by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(Unit) {
        scope.act {
            presets = Store.api().get("/api/currency/presets").list.filterIsInstance<JsonObject>()
            chosen = presets.filter { !it.bool("added") }.map { it.str("id") }.toSet()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("EASA currency (aeroplanes)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { p ->
                    val id = p.str("id")
                    val added = p.bool("added")
                    Row(Modifier.fillMaxWidth().clickable(enabled = !added) { chosen = if (id in chosen) chosen - id else chosen + id }) {
                        Checkbox(added || id in chosen, null, enabled = !added)
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(p.str("rule.name") + if (added) " (already added)" else "", fontWeight = FontWeight.SemiBold)
                            Text(p.str("description"), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text("Rating expiry dates (SEP 24 months, MEP and IR 12 months), proficiency checks and the medical are dates, " +
                    "not flight experience: keep them on the Licensing page.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button({
                scope.act("Currency rules added") {
                    Store.api().post("/api/currency/presets", jsonOf("ids" to chosen.toList()))
                    onSaved()
                }
            }, enabled = chosen.isNotEmpty()) { Text(if (chosen.isEmpty()) "Add" else "Add ${chosen.size}") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CurrencyDialog(initial: JsonObject, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var c by remember { mutableStateOf(initial) }
    var confirmDelete by remember { mutableStateOf(false) }
    fun set(p: String, v: Any) { c = c.with(p, toJson(v)) }
    val metrics = currencyMetrics()
    val categories = Store.aircrafts.collectAsState().value.flatMap { it.str("category").split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    val flights by Store.flights.collectAsState()
    val types = remember(flights) { flights.map { it.str("aircraft.model").trim() }.filter { it.isNotEmpty() }.distinct().sorted() }
    var subs by remember { mutableStateOf(subMetrics(c)) }
    fun setSubs(l: List<JsonObject>) { subs = l; c = c.with("sub_metrics", JsonPrimitive(JsonArray(l).toString())) }

    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.95f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (c.str("uuid") == "new") "New Currency" else "Edit Currency", style = MaterialTheme.typography.titleLarge)
                TextInput("Name", c.str("name"), { set("name", it) })
                Select("Metric", c.str("metric"), metrics, { set("metric", it) })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Select("Comparison", c.str("comparison"), COMPARISONS, { set("comparison", it) }, Modifier.weight(1f))
                    NumberInput(if ("time" in c.str("metric")) "Target (hours)" else "Target", c.int("target_value"), { set("target_value", it) }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Select("Time frame", c.str("time_frame.unit"), UNITS, { set("time_frame.unit", it) }, Modifier.weight(1f))
                    when (c.str("time_frame.unit")) {
                        "since" -> DateInput("Since", c.str("time_frame.since"), Store.dateFormat, { set("time_frame.since", it) }, Modifier.weight(1f))
                        "all_time" -> Spacer(Modifier.weight(1f))
                        else -> NumberInput("Value", c.int("time_frame.value"), { set("time_frame.value", it) }, Modifier.weight(1f))
                    }
                }
                TagsInput("Aircraft categories (filter)", c.str("filters"), categories, { set("filters", it) })
                TagsInput("Aircraft types (filter)", c.str("aircraft_types"), types, { set("aircraft_types", it) })
                Text("Sub-metrics (counted only on flights with the main metric)", style = MaterialTheme.typography.labelLarge)
                subs.forEachIndexed { i, s ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Select("Metric", s.str("metric"), metrics, { v -> setSubs(subs.toMutableList().also { it[i] = s.with("metric", v) }) }, Modifier.weight(2f))
                        Select("", s.str("comparison"), COMPARISONS, { v -> setSubs(subs.toMutableList().also { it[i] = s.with("comparison", v) }) }, Modifier.weight(1f))
                        NumberInput("Target", s.int("target_value"), { v -> setSubs(subs.toMutableList().also { it[i] = s.with("target_value", v) }) }, Modifier.weight(1f))
                        IconButton({ setSubs(subs.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Outlined.Delete, "Remove") }
                    }
                }
                TextButton({ setSubs(subs + jsonOf("id" to System.currentTimeMillis().toString(), "metric" to "time.pic_time", "comparison" to ">=", "target_value" to 0)) }) {
                    Text("Add sub-metric")
                }
                Row {
                    if (c.str("uuid") != "new") TextButton({ confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onDismiss) { Text("Cancel") }
                    Button({
                        scope.act("Currency saved") {
                            val body = c.with("time_frame.value", c.int("time_frame.value")).with("target_value", c.int("target_value"))
                            if (c.str("uuid") == "new") Store.api().post("/api/currency/new", body) else Store.api().put("/api/currency/${c.str("uuid")}", body)
                            onSaved()
                        }
                    }) { Text("Save") }
                }
            }
        }
    }
    if (confirmDelete) Confirm("Delete currency", "Delete ${c.str("name")}?", onConfirm = {
        scope.act("Currency deleted") { Store.api().delete("/api/currency/${c.str("uuid")}"); onSaved() }
    }, onDismiss = { confirmDelete = false })
}
