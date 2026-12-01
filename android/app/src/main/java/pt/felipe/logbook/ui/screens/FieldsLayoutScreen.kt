package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.engine.*
import pt.felipe.logbook.ui.*

/** Upstream's Standard Fields headers, in its groups: (id, label). */
private val HEADERS = listOf(
    listOf("date" to "Date"),
    listOf("departure" to "Departure Header", "dep_place" to "Place", "dep_time" to "Time"),
    listOf("arrival" to "Arrival Header", "arr_place" to "Place", "arr_time" to "Time"),
    listOf("aircraft" to "Aircraft Header", "model" to "Type", "reg" to "Reg"),
    listOf("spt" to "Single Pilot Header", "se" to "SE", "me" to "ME"),
    listOf("mcc" to "MCC Time", "total" to "Total Time", "pic_name" to "PIC Name"),
    listOf("landings" to "Landings", "land_day" to "Day", "land_night" to "Night"),
    listOf("oct" to "Operational Condition Time", "night" to "Night", "ifr" to "IFR"),
    listOf("pft" to "Pilot Function Time", "pic" to "PIC", "cop" to "CoPilot", "dual" to "Dual", "instr" to "Instr"),
    listOf("fstd" to "FSTD", "sim_type" to "Type", "sim_time" to "Time"),
    listOf("remarks" to "Remarks", "tags" to "Tags"),
)

private val FIELD_TYPES = listOf("text", "autocomplete", "number", "time", "duration", "enroute")
private val STATS_FUNCTIONS = mapOf(
    "text" to listOf("none", "count"), "autocomplete" to listOf("none", "count"),
    "number" to listOf("none", "sum", "average", "count"), "time" to listOf("none", "count"),
    "duration" to listOf("none", "sum", "average", "count"), "enroute" to listOf("none"),
)

/** Upstream's Settings → Fields & Layout: standard headers, custom fields, logbook columns. */
@Composable
fun FieldsLayoutScreen() {
    val scope = rememberCoroutineScope()
    val stored by Store.settings.collectAsState()
    val fields by Store.customFields.collectAsState()
    // Each card keeps its own draft and saves only its own part, so saving one
    // card neither drops nor saves the other card's unsaved edits.
    var s by remember(stored["standard_fields_headers"], stored["enable_custom_names"]) { mutableStateOf(stored) }
    var layout by remember(stored["logbook_profile"]) { mutableStateOf(stored) }
    var editing by remember { mutableStateOf<JsonObject?>(null) }
    var deleting by remember { mutableStateOf<JsonObject?>(null) }
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600

    Page("Fields & Layout") {
        Section("Standard Fields", action = {
            IconButton({
                scope.act {
                    val d = Store.api().get("/api/settings/standard-fields") as? JsonObject ?: return@act
                    d.forEach { (k, v) -> s = s.with("standard_fields_headers.$k", v) }
                }
            }) { Icon(Icons.Outlined.SettingsBackupRestore, "Restore defaults") }
            IconButton({
                scope.act("Settings saved") {
                    val body = Store.settings.value.with("standard_fields_headers", s.obj("standard_fields_headers"))
                        .with("enable_custom_names", s.bool("enable_custom_names"))
                    Store.api().put("/api/settings/general", body); Store.refresh()
                }
            }) {
                Icon(Icons.Outlined.Save, "Save settings")
            }
        }) {
            val custom = s.bool("enable_custom_names")
            SwitchRow("Enable custom names for standard fields", custom, { s = s.with("enable_custom_names", toJson(it)) })
            HEADERS.forEach { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.forEachIndexed { i, (id, label) ->
                        val path = "standard_fields_headers.$id"
                        TextInput(label, s.str(path), { s = s.with(path, toJson(it)) },
                            Modifier.weight(if (i == 0 && group.size > 1) 2f else 1f), enabled = custom)
                    }
                }
            }
        }

        Section("Custom Fields", action = {
            IconButton({ editing = jsonOf("uuid" to "new", "name" to "", "pdf_header" to "", "description" to "", "category" to "Custom",
                "pdf_category" to "", "type" to "text", "stats_function" to "none") }) { Icon(Icons.Outlined.Add, "New custom field") }
        }) {
            if (fields.isEmpty()) Text("No custom fields", style = MaterialTheme.typography.bodySmall)
            fields.forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(f.str("name"))
                        Text(dot(f.str("category"), f.str("type"), f.str("stats_function")), style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton({ editing = f }) { Icon(Icons.Outlined.Edit, "Edit ${f.str("name")}") }
                    IconButton({ deleting = f }) { Icon(Icons.Outlined.Delete, "Delete ${f.str("name")}") }
                }
            }
        }

        LayoutSection(layout, wide, onChange = { layout = it }, onSave = {
            scope.act("Layout settings saved") { Store.api().put("/api/settings/profile", layout); Store.refresh() }
        })
    }

    editing?.let { CustomFieldDialog(it, fields, onDismiss = { editing = null }) { f ->
        val isNew = f.str("uuid") == "new"
        scope.act(if (isNew) "Custom field created" else "Custom field updated") {
            if (isNew) Store.api().post("/api/custom-fields/new", f) else Store.api().put("/api/custom-fields/${f.str("uuid")}", f)
            editing = null
            Store.refresh()
        }
    } }
    deleting?.let { f ->
        Confirm("Delete custom field", "Delete \"${f.str("name")}\"? Its values stay in the flight records but are no longer shown.", onConfirm = {
            scope.act("Custom field deleted") { Store.api().delete("/api/custom-fields/${f.str("uuid")}"); Store.refresh() }
        }, onDismiss = { deleting = null })
    }
}

@Composable
private fun LayoutSection(s: JsonObject, wide: Boolean, onChange: (JsonObject) -> Unit, onSave: () -> Unit) {
    val all = logbookColumns(ordered = false)
    val hidden = s.arr("logbook_profile.table_hidden_columns").map { it.str("") }
    val visible = visibleColumns(all, s.arr("logbook_profile.table_columns").map { it.str("") }, hidden)
    val ids = visible.map { it.field }
    val available = all.filter { it.field !in ids }
    fun save(order: List<String>, hide: List<String>) = onChange(
        s.with("logbook_profile.table_columns", toJson(order)).with("logbook_profile.table_hidden_columns", toJson(hide.distinct())))
    fun label(c: Col) = when (c.field) {
        "record_number" -> "Record #"; "has_track" -> "Track"; "has_attachment" -> "Attachment"
        else -> c.header
    }
    // Column name with its group (Departure, Pilot Function Time...) underneath.
    val name: @Composable RowScope.(Col) -> Unit = { c ->
        Column(Modifier.weight(1f)) {
            Text(label(c), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (c.group.isNotEmpty()) Text(c.group, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.secondary)
        }
    }

    Section("Logbook Table Layout", action = {
        IconButton({ save(emptyList(), emptyList()) }) { Icon(Icons.Outlined.SettingsBackupRestore, "Restore column order and visibility") }
        IconButton(onSave) { Icon(Icons.Outlined.Save, "Save layout settings") }
    }) {
        Text("Move visible columns up or down, or add and remove them, then save.", style = MaterialTheme.typography.bodySmall)
        val visibleList: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                Text("Visible columns (${visible.size})", style = MaterialTheme.typography.titleSmall)
                visible.forEachIndexed { i, c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        name(c)
                        IconButton({ save(ids.toMutableList().apply { add(i - 1, removeAt(i)) }, hidden) }, enabled = i > 0) {
                            Icon(Icons.Outlined.KeyboardArrowUp, "Move ${label(c)} up") }
                        IconButton({ save(ids.toMutableList().apply { add(i + 1, removeAt(i)) }, hidden) }, enabled = i < ids.lastIndex) {
                            Icon(Icons.Outlined.KeyboardArrowDown, "Move ${label(c)} down") }
                        IconButton({ save(ids - c.field, hidden + c.field) }) { Icon(Icons.Outlined.RemoveCircleOutline, "Hide ${label(c)}") }
                    }
                }
                if (visible.isEmpty()) Text("No visible columns. Add columns from the available list.", style = MaterialTheme.typography.bodySmall)
            }
        }
        val availableList: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                Text("Available columns", style = MaterialTheme.typography.titleSmall)
                available.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        name(c)
                        IconButton({ save(ids + c.field, hidden - c.field) }) { Icon(Icons.Outlined.AddCircleOutline, "Show ${label(c)}") }
                    }
                }
                if (available.isEmpty()) Text("All columns are visible.", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { availableList(Modifier.weight(1f)); visibleList(Modifier.weight(1f)) }
        else { visibleList(Modifier); HorizontalDivider(); availableList(Modifier) }
    }
}

@Composable
private fun CustomFieldDialog(start: JsonObject, fields: List<JsonObject>, onDismiss: () -> Unit, onSave: (JsonObject) -> Unit) {
    var f by remember(start) { mutableStateOf(start) }
    fun set(k: String, v: String) { f = f.with(k, toJson(v)) }
    val isNew = start.str("uuid") == "new"
    val wasText = start.str("type") in listOf("text", "autocomplete")
    val n: (String) -> String = { Store.fieldName(it) }
    val defaults = listOf("Custom", n("departure"), n("arrival"), n("aircraft"), n("spt"), n("mcc"), n("total"),
        n("landings"), n("oct"), n("pft"), n("fstd"), n("remarks"))
    val categories = (defaults + fields.map { it.str("category").trim() }.filter { it.isNotEmpty() }).distinct().sorted()
    val types = if (isNew) FIELD_TYPES else if (wasText) listOf("text", "autocomplete") else listOf(start.str("type"))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New Custom Field" else "Edit Custom Field") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput("Name", f.str("name"), { set("name", it) })
                TextInput("PDF Header", f.str("pdf_header"), { set("pdf_header", it) })
                TextInput("Description", f.str("description"), { set("description", it) })
                AutoInput("Category", f.str("category"), categories, { set("category", it) })
                TextInput("PDF Category", f.str("pdf_category"), { set("pdf_category", it) }, enabled = f.str("category") !in defaults)
                Select("Type", f.str("type"), types.map { it to it }, { t ->
                    set("type", t)
                    val allowed = STATS_FUNCTIONS.getValue(t)
                    if (f.str("stats_function") !in allowed) set("stats_function", allowed.first())
                })
                Select("Stats Function", f.str("stats_function"), STATS_FUNCTIONS[f.str("type")].orEmpty().map { it to it }, { set("stats_function", it) })
            }
        },
        confirmButton = { TextButton({ onSave(f) }, enabled = f.str("name").isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
