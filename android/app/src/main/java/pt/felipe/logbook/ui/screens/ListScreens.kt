package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import pt.felipe.logbook.data.*
import pt.felipe.logbook.engine.*
import pt.felipe.logbook.ui.*

// Aircrafts, Airports, Persons and Attachments: the web logbook's list pages.

private val AUTO_FILL = listOf("se_time" to "SE", "me_time" to "ME", "mcc_time" to "MCC", "ifr_time" to "IFR",
    "pic_time" to "PIC", "co_pilot_time" to "Co-pilot", "dual_time" to "Dual", "instructor_time" to "Instructor")

@Composable
fun AircraftsScreen() {
    val scope = rememberCoroutineScope()
    val aircrafts by Store.aircrafts.collectAsState()
    val models by Store.models.collectAsState()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var editAircraft by remember { mutableStateOf<JsonObject?>(null) }
    var editModel by remember { mutableStateOf<JsonObject?>(null) }
    val tf = Store.timeFormat
    val allCategories = (aircrafts.flatMap { it.str("category").split(',') } + models.flatMap { it.str("category").split(',') })
        .map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()

    Page("Aircrafts", scroll = false) {
        TabRow(tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Aircrafts") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Types & categories") })
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (tab == 0) items(aircrafts, key = { it.str("reg") }) { a ->
                ListRow(a.str("reg"), dot(a.str("model"), a.str("category")), formatTime(a.int("total_time"), tf, true)) { editAircraft = a }
            } else items(models, key = { it.str("model") }) { m ->
                ListRow(m.str("model"), m.str("category"), formatTime(m.int("total_time"), tf, true)) { editModel = m }
            }
        }
    }
    editAircraft?.let { a0 ->
        var a by remember(a0) { mutableStateOf(a0) }
        EditDialog("Edit aircraft", onDismiss = { editAircraft = null }, onSave = {
            scope.act("Aircraft updated") { Store.api().put("/api/aircraft/update", a); Store.refresh(); editAircraft = null }
        }) {
            TextInput("Registration", a.str("reg"), {}, Modifier, upper = true)
            AutoInput("Type", a.str("model"), models.map { it.str("model") }, { a = a.with("model", it) }, upper = true)
            Text("Categories for type: ${a.str("model_category")}", style = MaterialTheme.typography.bodySmall)
            TagsInput("Custom aircraft categories", a.str("custom_category"), allCategories, { a = a.with("custom_category", it) })
        }
    }
    editModel?.let { m0 ->
        var m by remember(m0) { mutableStateOf(m0) }
        EditDialog("Edit type", onDismiss = { editModel = null }, onSave = {
            scope.act("Type updated") { Store.api().put("/api/aircraft/models-categories", m); Store.refresh(); editModel = null }
        }) {
            TextInput("Type", m.str("model"), {}, Modifier)
            TagsInput("Categories", m.str("category"), allCategories, { m = m.with("category", it) })
            Text("Fill these with the total time on new records", style = MaterialTheme.typography.labelLarge)
            AUTO_FILL.forEach { (k, label) -> SwitchRow(label, m.bool("time_fields_auto_fill.$k"), { m = m.with("time_fields_auto_fill.$k", it) }) }
        }
    }
}

@Composable
fun ListRow(title: String, subtitle: String, trailing: String = "", onClick: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            Text(trailing, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun EditDialog(title: String, onDismiss: () -> Unit, onSave: () -> Unit, extra: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(Modifier.verticalScrollable(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) },
        confirmButton = { Row { extra(); TextButton(onDismiss) { Text("Cancel") }; TextButton(onSave) { Text("Save") } } },
    )
}

@Composable
private fun Modifier.verticalScrollable() = this.then(Modifier.verticalScroll(rememberScrollState()))

@Composable
fun AirportsScreen() {
    val scope = rememberCoroutineScope()
    val stored by Store.settings.collectAsState()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var custom by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var edit by remember { mutableStateOf<JsonObject?>(null) }
    var source by remember(stored) { mutableStateOf(stored.str("airports_db_source")) }
    var noIcao by remember(stored) { mutableStateOf(stored.bool("no_icao_filter")) }
    var updating by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    suspend fun loadCustom() { custom = Store.api().get("/api/airport/custom-list").list.filterIsInstance<JsonObject>() }
    LaunchedEffect(Unit) { scope.act { loadCustom(); all = Store.api().get("/api/airport/standard-list").list.filterIsInstance<JsonObject>() } }
    LaunchedEffect(query, all) {
        val q = query.trim()
        results = if (q.length < 2) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { all.filter {
            it.str("icao").contains(q, true) || it.str("iata").contains(q, true) || it.str("name").contains(q, true) || it.str("city").contains(q, true)
        }.take(50) }
    }

    Page("Airports", fab = { FloatingActionButton({ edit = jsonOf("icao" to "", "name" to "", "city" to "", "country" to "", "elevation" to 0, "lat" to 0.0, "lon" to 0.0, "new" to true) }) {
        Icon(Icons.Outlined.Add, "New custom airport") } }) {
        Section("Airports database") {
            Text("${all.size} airports", style = MaterialTheme.typography.bodySmall)
            TextInput("Source", source, { source = it })
            SwitchRow("Include airports without ICAO code", noIcao, { noIcao = it })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ scope.act("Saved") { Store.api().put("/api/settings/airports", stored.with("airports_db_source", source).with("no_icao_filter", noIcao)); Store.refresh() } }) { Text("Save source") }
                Button({
                    scope.act("Airports database updated") {
                        updating = true
                        try { Store.api().post("/api/airport/update-db"); Store.airportsRebuilt(); all = Store.api().get("/api/airport/standard-list").list.filterIsInstance<JsonObject>() }
                        finally { updating = false }
                    }
                }, enabled = !updating) { Text(if (updating) "Updating…" else "Update now") }
            }
        }
        Section("Custom airports") {
            if (custom.isEmpty()) Text("None", style = MaterialTheme.typography.bodySmall)
            custom.forEach { a -> ListRow(a.str("icao"), dot(a.str("name"), "${a.str("city")} ${a.str("country")}")) { edit = a } }
        }
        Section("Search") {
            TextInput("ICAO, IATA, name or city", query, { query = it })
            results.forEach { a -> ListRow("${a.str("icao")} ${a.str("iata")}", dot(a.str("name"), listOf(a.str("city"), a.str("country")).filter { it.isNotBlank() }.joinToString(", ")), "%.4f, %.4f".format(a.double("lat"), a.double("lon"))) {
                // Copy to custom airport, as upstream's button: a new custom airport starting from this one.
                edit = jsonOf("icao" to a.str("icao"), "name" to a.str("name"), "city" to a.str("city"), "country" to a.str("country"),
                    "elevation" to a.int("elevation"), "lat" to a.double("lat"), "lon" to a.double("lon"), "new" to true)
            } }
            if (results.isNotEmpty()) Text("Tap an airport to copy it to a new custom airport.", style = MaterialTheme.typography.bodySmall)
        }
    }
    edit?.let { a0 ->
        var a by remember(a0) { mutableStateOf(a0) }
        val isNew = a0.bool("new")
        var confirmDelete by remember { mutableStateOf(false) }
        EditDialog(if (isNew) "New custom airport" else "Edit custom airport", onDismiss = { edit = null }, onSave = {
            scope.act("Custom airport saved") {
                val body = JsonObject(a - "new").with("elevation", a.str("elevation").toIntOrNull() ?: 0)
                    .with("lat", a.str("lat").toDoubleOrNull() ?: 0.0).with("lon", a.str("lon").toDoubleOrNull() ?: 0.0)
                if (isNew) Store.api().post("/api/airport/custom", body) else Store.api().put("/api/airport/custom", body)
                loadCustom(); edit = null
            }
        }, extra = { if (!isNew) TextButton({ confirmDelete = true }) { Text("Delete") } }) {
            TextInput("Code (ICAO)", a.str("icao"), { if (isNew) a = a.with("icao", it) }, upper = true)
            TextInput("Name", a.str("name"), { a = a.with("name", it) })
            TextInput("City", a.str("city"), { a = a.with("city", it) })
            TextInput("Country", a.str("country"), { a = a.with("country", it) })
            TextInput("Elevation (ft)", a.str("elevation"), { a = a.with("elevation", it) }, keyboard = KeyboardType.Number)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput("Latitude", a.str("lat"), { a = a.with("lat", it) }, Modifier.weight(1f), keyboard = KeyboardType.Decimal)
                TextInput("Longitude", a.str("lon"), { a = a.with("lon", it) }, Modifier.weight(1f), keyboard = KeyboardType.Decimal)
            }
        }
        if (confirmDelete) Confirm("Delete custom airport", "Delete ${a.str("icao")}?", onConfirm = {
            scope.act("Custom airport removed") { Store.api().delete("/api/airport/custom", a); loadCustom(); edit = null }
        }, onDismiss = { confirmDelete = false })
    }
}

@Composable
fun PersonsScreen() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var edit by remember { mutableStateOf<JsonObject?>(null) }
    suspend fun load() { list = Store.api().get("/api/person/list").list.filterIsInstance<JsonObject>() }
    LaunchedEffect(Unit) { scope.act { load() } }
    Page("Persons", fab = { FloatingActionButton({ edit = jsonOf("uuid" to "", "first_name" to "", "middle_name" to "", "last_name" to "", "phone" to "", "email" to "", "remarks" to "") }) {
        Icon(Icons.Outlined.PersonAdd, "New person") } }) {
        if (list.isEmpty()) Text("No persons yet.")
        list.sortedBy { personName(it) }.forEach { p -> ListRow(personName(p), dot(p.str("email"), p.str("phone"))) { nav.go("person/${p.str("uuid")}") } }
    }
    edit?.let { PersonDialog(it, { edit = null }) { scope.act { load() } } }
}

@Composable
private fun PersonDialog(p0: JsonObject, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var p by remember(p0) { mutableStateOf(p0) }
    EditDialog(if (p0.str("uuid").isEmpty()) "New person" else "Edit person", onDismiss, onSave = {
        scope.act("Person saved") {
            if (p.str("uuid").isEmpty()) Store.api().post("/api/person", p) else Store.api().put("/api/person", p)
            onDismiss(); onSaved()
        }
    }) {
        listOf("first_name" to "First name", "middle_name" to "Middle name", "last_name" to "Last name", "phone" to "Phone", "email" to "Email")
            .forEach { (k, l) -> TextInput(l, p.str(k), { p = p.with(k, it) }) }
        TextInput("Remarks", p.str("remarks"), { p = p.with("remarks", it) }, singleLine = false)
    }
}

@Composable
fun PersonScreen(id: String) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var p by remember { mutableStateOf<JsonObject?>(null) }
    var logs by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    suspend fun load() {
        p = Store.api().get("/api/person/$id") as JsonObject
        logs = Store.api().get("/api/person/logs-for-person/$id").list.filterIsInstance<JsonObject>()
    }
    LaunchedEffect(id) { scope.act { load() } }
    val person = p ?: run { Page("Person", back = true) { LinearProgressIndicator(Modifier.fillMaxWidth()) }; return }
    Page(personName(person), back = true, actions = {
        IconButton({ editing = true }) { Icon(Icons.Outlined.Edit, "Edit") }
        IconButton({ confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete") }
    }) {
        Section("Contact") {
            listOf("phone" to "Phone", "email" to "Email", "remarks" to "Remarks").forEach { (k, l) ->
                if (person.str(k).isNotBlank()) Text("$l: ${person.str(k)}")
            }
        }
        Section("Flights (${logs.size})") {
            logs.forEach { l ->
                ListRow("${formatDate(l.str("date"), Store.dateFormat)} ${l.str("departure")}-${l.str("arrival")}".trim(),
                    dot("${l.str("aircraft.model")} ${l.str("aircraft.reg_name")} ${l.str("sim_type")}", l.str("role")), l.str("total_time")) {
                    nav.go("flight/${l.str("log_uuid")}")
                }
            }
        }
    }
    if (editing) PersonDialog(person, { editing = false }) { scope.act { load() } }
    if (confirmDelete) Confirm("Delete person", "Delete ${personName(person)}? They are removed from every flight.", onConfirm = {
        scope.act("Person deleted") { Store.api().delete("/api/person/$id"); nav.back() }
    }, onDismiss = { confirmDelete = false })
}

@Composable
fun AttachmentsScreen() {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { scope.act { list = Store.api().get("/api/attachment/list").list.filterIsInstance<JsonObject>() } }
    val shown = list.filter { query.isBlank() || it.str("document_name").contains(query, true) || it.str("flight_info").contains(query, true) }
    Page("Attachments", actions = {
        IconButton({
            scope.act {
                val zip = Store.api().bytes("/api/attachment/zip-download", "POST", jsonOf("ids" to shown.map { it.str("uuid") }))
                openFile(ctx, "attachments.zip", zip, share = true)
            }
        }, enabled = shown.isNotEmpty()) { Icon(Icons.Outlined.Download, "Download all shown") }
    }) {
        TextInput("Search", query, { query = it })
        if (shown.isEmpty()) Text("No attachments.")
        shown.forEach { a ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable {
                        scope.act {
                            val full = Store.api().get("/api/attachment/${a.str("uuid")}")
                            openFile(ctx, a.str("document_name"), android.util.Base64.decode(full.str("document"), android.util.Base64.DEFAULT))
                        }
                    }) {
                        Text(a.str("document_name"), style = MaterialTheme.typography.titleSmall)
                        Text("${formatDate(a.str("flight_date"), Store.dateFormat)} ${a.str("flight_info")} · ${a.int("document_size") / 1024} kB", style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton({ nav.go("flight/${a.str("record_id")}") }) { Icon(Icons.Outlined.FlightTakeoff, "Open flight") }
                }
            }
        }
    }
}

/** Non-empty parts joined with " · ", so a missing value leaves no stray dot. */
fun dot(vararg parts: String) = parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")
