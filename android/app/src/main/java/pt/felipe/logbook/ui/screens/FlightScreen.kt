package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NavigateBefore
import androidx.compose.material.icons.automirrored.outlined.NavigateNext
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import pt.felipe.logbook.data.*
import pt.felipe.logbook.engine.*
import pt.felipe.logbook.ui.*

/** Prefill for a new record (copy, return flight), handed over by the screen that navigates. */
object NewFlight { var prefill: JsonObject? = null }

private val TIME_FIELDS = listOf(
    "time.total_time" to "total", "time.se_time" to "se", "time.me_time" to "me", "time.mcc_time" to "mcc",
    "time.night_time" to "night", "time.ifr_time" to "ifr", "time.pic_time" to "pic",
    "time.co_pilot_time" to "cop", "time.dual_time" to "dual", "time.instructor_time" to "instr",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlightScreen(id: String) {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val flights by Store.flights.collectAsState()
    val customFields by Store.customFields.collectAsState()
    val models by Store.models.collectAsState()
    val settings by Store.settings.collectAsState()
    var flight by remember(id) { mutableStateOf(if (id == "new") (NewFlight.prefill ?: newFlight()).also { NewFlight.prefill = null } else null) }
    var menu by remember { mutableStateOf(false) }
    var signing by remember { mutableStateOf(false) }
    var signature by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var edited by remember(id) { mutableStateOf(setOf<String>()) }     // time fields the pilot typed in
    var autoFilled by remember(id) { mutableStateOf(setOf<String>()) } // model fields the form fills
    val tf = Store.timeFormat
    val visibility = settings.obj("logbook_profile.fields_visibility")
    fun visible(key: String) = visibility[key]?.let { (it as? JsonPrimitive)?.content != "false" } ?: true

    LaunchedEffect(id) {
        if (id != "new") scope.act {
            flight = Store.api().get("/api/logbook/$id") as JsonObject
            signature = Store.api().get("/api/logbook/$id/signature").let { (it as? JsonPrimitive)?.content ?: it.str("signature") }
        }
    }
    val f = flight ?: run { Page("Flight record", back = true) { LinearProgressIndicator(Modifier.fillMaxWidth()) }; return }
    fun set(path: String, v: Any) { flight = flight!!.with(path, toJson(v)) }

    // Auto-fill PIC time for "Self" and model defaults on new records, as the web form does.
    // Fork: the model's fields (SE or ME) and cross-country time (away from the departure) follow the
    // total, as the total follows the block times, until the pilot types in that field (also while the
    // field is hidden, so stats and currency keep counting it). A model change clears what the previous
    // model filled.
    LaunchedEffect(f.str("pic_name"), f.int("time.total_time"), f.str("aircraft.model"), f.str("departure.place"), f.str("arrival.place")) {
        if (f.str("uuid") != "new") return@LaunchedEffect
        val total = f.int("time.total_time")
        var next = f
        if (f.str("pic_name") == Store.selfPic && f.int("time.pic_time") == 0 && total > 0) next = next.with("time.pic_time", total)
        val autoKeys = models.firstOrNull { it.str("model") == f.str("aircraft.model") }?.obj("time_fields_auto_fill")
            ?.filterValues { (it as? JsonPrimitive)?.content == "true" }?.keys.orEmpty()
        for (k in autoKeys + autoFilled) if ("time.$k" !in edited) next = next.with("time.$k", if (k in autoKeys) total else 0)
        autoFilled = autoKeys.filterTo(mutableSetOf()) { "time.$it" !in edited }
        if ("time.cc_time" !in edited) next = next.with("time.cc_time", crossCountryOf(f.str("departure.place"), f.str("arrival.place"), total))
        if (next != f) flight = next
    }

    suspend fun distance(fl: JsonObject): Double {
        val route = listOf(fl.str("departure.place")) + enrouteOf(fl) + listOf(fl.str("arrival.place"))
        var d = 0.0
        for (i in 0 until route.size - 1) {
            if (route[i].isBlank() || route[i + 1].isBlank()) continue
            d += runCatching { Store.api().get("/api/distance/${route[i]}/${route[i + 1]}").toString().toDouble() }.getOrDefault(0.0)
        }
        return d
    }
    val fieldIds = customFields.map { it.str("uuid") }.toSet()

    // Times left: block time, the time fields that equalled the old total, then night time.
    fun onClockLeave() = scope.act {
        val fl = flight ?: return@act
        val total = blockMinutes(fl.str("departure.time"), fl.str("arrival.time")) ?: return@act
        val old = fl.int("time.total_time")
        var next = fl.with("time.total_time", total)
        TIME_KEYS.filter { it != "total_time" && it != "night_time" }.forEach { k ->
            if (old != 0 && fl.int("time.$k") == old) next = next.with("time.$k", total)
        }
        if (next.str("date").isNotEmpty() && next.str("departure.place").isNotEmpty() && next.str("arrival.place").isNotEmpty()) {
            val night = Store.api().post("/api/logbook/night", forApi(next, fieldIds)).str("data").toIntOrNull() ?: 0
            next = next.with("time.night_time", night)
        }
        flight = next
    }
    fun onPlaceLeave() = scope.act {
        val fl = flight ?: return@act
        if (fl.str("track").isEmpty()) distance(fl).takeIf { it > 0 }?.let { flight = flight!!.with("distance", it) }
    }

    // Times that should add up and don't: shown while editing, and asked about on save.
    val issues = checkFlight(f) { formatTime(it, Store.timeFormat, formatZero = true) }
    fun doSave() = scope.act("Flight record saved") {
        val body = forApi(flight!!, fieldIds)
        if (f.str("uuid") == "new") {
            val newId = Store.api().post("/api/logbook/new", body).str("data")
            f["copy_persons"]?.let { (it as? JsonPrimitive)?.content }?.takeIf { it.isNotEmpty() }?.let { from ->
                Store.api().post("/api/person/copy-flight-record", jsonOf("from_uuid" to from, "to_uuid" to newId))
            }
            Store.refresh()
            nav.controller.popBackStack()
            nav.go("flight/$newId")
        } else {
            Store.api().put("/api/logbook/${f.str("uuid")}", body)
            Store.refresh()
        }
    }

    fun save() { if (issues.isNotEmpty()) confirmSave = true else doSave() }

    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val n: (String) -> String = { Store.fieldNameF(it) }
    Page(
        if (f.str("uuid") == "new") "New flight record" else "Flight record",
        back = true,
        actions = {
            if (f.str("prev_uuid").isNotEmpty()) IconButton({ nav.controller.popBackStack(); nav.go("flight/${f.str("prev_uuid")}") }) {
                Icon(Icons.AutoMirrored.Outlined.NavigateBefore, "Previous")
            }
            if (f.str("next_uuid").isNotEmpty()) IconButton({ nav.controller.popBackStack(); nav.go("flight/${f.str("next_uuid")}") }) {
                Icon(Icons.AutoMirrored.Outlined.NavigateNext, "Next")
            }
            IconButton(::save) { Icon(Icons.Outlined.Save, "Save flight record") }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("New flight record") }, { menu = false; nav.controller.popBackStack(); nav.go("flight/new") },
                        leadingIcon = { Icon(Icons.Outlined.Add, null) })
                    if (f.str("uuid") != "new") {
                        DropdownMenuItem({ Text("Copy flight record") }, {
                            menu = false
                            NewFlight.prefill = JsonObject(f - "signature" - "track" - "prev_uuid" - "next_uuid").with("uuid", "new")
                            nav.controller.popBackStack(); nav.go("flight/new"); Toast.show("Flight record copied")
                        }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) })
                        DropdownMenuItem({ Text("Return flight") }, {
                            menu = false
                            NewFlight.prefill = newFlight()
                                .with("date", if (f.str("arrival.time") < f.str("departure.time") && f.str("arrival.time").length == 4)
                                    java.time.LocalDate.parse(f.str("date")).plusDays(1).toString() else f.str("date"))
                                .with("departure.place", f.str("arrival.place")).with("arrival.place", f.str("departure.place"))
                                .with("aircraft", f.obj("aircraft")).with("pic_name", f.str("pic_name"))
                                .with("copy_persons", f.str("uuid"))
                            nav.controller.popBackStack(); nav.go("flight/new")
                        }, leadingIcon = { Icon(Icons.Outlined.SwapHoriz, null) })
                        DropdownMenuItem({ Text("Sign flight record") }, { menu = false; signing = true },
                            leadingIcon = { Icon(Icons.Outlined.Draw, null) })
                        DropdownMenuItem({ Text(if (f.bool("new_pdf_page")) "Unmark new PDF page" else "Start a new PDF page here") }, {
                            menu = false
                            scope.act("Flight record ${if (f.bool("new_pdf_page")) "unmarked" else "marked"}") {
                                Store.api().put("/api/logbook/${f.str("uuid")}/new-pdf-page", JsonPrimitive(!f.bool("new_pdf_page")))
                                flight = flight!!.with("new_pdf_page", !f.bool("new_pdf_page"))
                            }
                        }, leadingIcon = { Icon(Icons.Outlined.InsertPageBreak, null) })
                        if (f.int("has_track") > 0 || f.str("track").isNotEmpty()) DropdownMenuItem({ Text("Reset track log") }, {
                            menu = false
                            scope.act("Track log reset") {
                                Store.api().delete("/api/logbook/track/${f.str("uuid")}")
                                flight = Store.api().get("/api/logbook/${f.str("uuid")}") as JsonObject
                                Store.refresh()
                            }
                        }, leadingIcon = { Icon(Icons.Outlined.LayersClear, null) })
                        DropdownMenuItem({ Text("Delete flight record") }, { menu = false; confirmDelete = true },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null) })
                    }
                }
            }
        },
    ) {
        if (issues.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Times don't add up", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                issues.forEach { Text("• ${it.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer) }
            }
        }
        Section("Flight") {
            val cols = if (wide) 4 else 2
            @Composable fun RowScope.cell(content: @Composable () -> Unit) = Box(Modifier.weight(1f)) { content() }
            @Composable fun Grid(items: List<@Composable () -> Unit>) {
                items.chunked(cols).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { cell(it) }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            DateInput(n("date"), f.str("date"), Store.dateFormat, { set("date", it) })
            val places = remember(flights) { flights.flatMap { listOf(it.str("departure.place"), it.str("arrival.place")) }.distinct().sorted() }
            Grid(buildList {
                if (visible("departure.place")) add { AutoInput("${n("departure")} ${n("dep_place")}", f.str("departure.place"), places, { set("departure.place", it) }, upper = true, onLeave = ::onPlaceLeave) }
                if (visible("departure.time")) add { ClockInput("${n("departure")} ${n("dep_time")}", f.str("departure.time"), { set("departure.time", it) }, onLeave = ::onClockLeave) }
                if (visible("arrival.place")) add { AutoInput("${n("arrival")} ${n("arr_place")}", f.str("arrival.place"), places, { set("arrival.place", it) }, upper = true, onLeave = ::onPlaceLeave) }
                if (visible("arrival.time")) add { ClockInput("${n("arrival")} ${n("arr_time")}", f.str("arrival.time"), { set("arrival.time", it) }, onLeave = ::onClockLeave) }
                if (visible("landings.day")) add { NumberInput("${n("land_day")} ${n("landings")}", f.int("landings.day"), { set("landings.day", it) }) }
                if (visible("landings.night")) add { NumberInput("${n("land_night")} ${n("landings")}", f.int("landings.night"), { set("landings.night", it) }) }
            })
        }
        Section(n("aircraft")) {
            val types = remember(models, flights) { (models.map { it.str("model") } + flights.map { it.str("aircraft.model") }).distinct().sorted() }
            val regs = remember(flights, f.str("aircraft.model")) {
                flights.filter { f.str("aircraft.model").isEmpty() || it.str("aircraft.model") == f.str("aircraft.model") }
                    .map { it.str("aircraft.reg_name") }.distinct().sorted()
            }
            val pics = remember(flights) { (listOf(Store.selfPic) + flights.map { it.str("pic_name").trim() }).filter { it.isNotEmpty() }.distinct() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (visible("aircraft.model")) AutoInput(n("model"), f.str("aircraft.model"), types, { set("aircraft.model", it) }, Modifier.weight(1f), upper = true)
                if (visible("aircraft.reg_name")) AutoInput(n("reg"), f.str("aircraft.reg_name"), regs, { v ->
                    set("aircraft.reg_name", v)
                    // A known registration fills in its type.
                    if (f.str("aircraft.model").isEmpty()) flights.firstOrNull { it.str("aircraft.reg_name") == v }?.let { set("aircraft.model", it.str("aircraft.model")) }
                }, Modifier.weight(1f), upper = true)
            }
            if (visible("pic_name")) AutoInput(n("pic_name"), f.str("pic_name"), pics, { set("pic_name", it) })
        }
        Section(n("total")) {
            val shown = (TIME_FIELDS + if (settings.bool("show_cc_time")) listOf("time.cc_time" to "cc") else emptyList()).filter { visible(it.first) }
            val cols = if (wide) 4 else 2
            shown.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (key, name) ->
                        TimeInput(n(name), f.int(key), { edited = edited + key; set(key, it) }, Modifier.weight(1f),
                            total = if (key == "time.total_time") null else f.int("time.total_time"), format = tf)
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (visible("sim.type") || visible("sim.time")) Section(n("fstd")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (visible("sim.type")) TextInput("${n("fstd")} ${n("sim_type")}", f.str("sim.type"), { set("sim.type", it) }, Modifier.weight(1f))
                if (visible("sim.time")) TimeInput("${n("fstd")} ${n("sim_time")}", f.int("sim.time"), { set("sim.time", it) }, Modifier.weight(1f), total = f.int("time.total_time"), format = tf)
            }
        }
        if (customFields.isNotEmpty()) Section("Custom fields") {
            val cf = customFieldsOf(f)
            customFields.forEach { field ->
                val uid = field.str("uuid")
                val label = field.str("name")
                val v = cf.str(uid)
                val setCf: (String) -> Unit = { flight = flight!!.withCustomField(uid, it) }
                when (field.str("type")) {
                    "duration" -> TimeInput(label, v.toIntOrNull() ?: 0, { setCf(it.toString()) }, total = f.int("time.total_time"), format = tf)
                    "number" -> TextInput(label, v, setCf, keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal)
                    "time" -> ClockInput(label, v, setCf)
                    "enroute" -> TextInput(label, v, setCf, upper = true, onLeave = ::onPlaceLeave)
                    "autocomplete" -> AutoInput(label, v, remember(flights) { flights.map { customFieldsOf(it).str(uid).trim() }.filter { it.isNotEmpty() }.distinct().sorted() }, setCf)
                    else -> TextInput(label, v, setCf)
                }
            }
        }
        Section(n("remarks")) {
            if (visible("tags")) TagsInput(n("tags"), f.str("tags"),
                remember(flights) { flights.flatMap { it.str("tags").split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted() },
                { set("tags", it) })
            if (visible("remarks")) TextInput(n("remarks"), f.str("remarks"), { set("remarks", it) }, singleLine = false, minLines = 2)
            if (signature.isNotEmpty()) decodeDataUrl(signature)?.let {
                Text("Signature", style = MaterialTheme.typography.labelMedium)
                Image(it, "Signature", Modifier.height(64.dp))
            }
        }
        if (f.str("uuid") != "new") {
            FlightAttachments(f.str("uuid")) { scope.act { flight = Store.api().get("/api/logbook/${f.str("uuid")}") as JsonObject; Store.refresh() } }
            FlightPersons(f.str("uuid"))
        }
        if (f.str("departure.place").isNotEmpty() || f.str("track").isNotEmpty()) Section("Flight Map") {
            FlightMap(listOf(f), height = if (wide) 360.dp else 240.dp)
            if (f.double("distance") > 0) Text("Distance: %.0f NM".format(f.double("distance")), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(72.dp))
    }

    if (signing) SignatureDialog("Sign flight record", signature, { sig ->
        signing = false
        scope.act("Signature saved") {
            Store.api().put("/api/logbook/${f.str("uuid")}/signature", JsonPrimitive(sig))
            signature = sig
        }
    }, { signing = false })
    if (confirmSave) Confirm("Times don't add up", issues.joinToString("\n") { "• ${it.message}" } + "\n\nSave anyway?",
        confirm = "Save anyway", onConfirm = ::doSave, onDismiss = { confirmSave = false })
    if (confirmDelete) Confirm("Delete flight record", "Delete ${route(f)} on ${formatDate(f.str("date"), Store.dateFormat)}?", onConfirm = {
        scope.act("Flight record deleted") {
            Store.api().delete("/api/logbook/${f.str("uuid")}")
            Store.refresh()
            nav.back()
        }
    }, onDismiss = { confirmDelete = false })
}

@Composable
private fun FlightAttachments(uuid: String, onTrack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var toDelete by remember { mutableStateOf<JsonObject?>(null) }
    suspend fun load() { items = Store.api().get("/api/attachment/list/$uuid").list.filterIsInstance<JsonObject>() }
    LaunchedEffect(uuid) { runCatching { load() } }
    val pick = rememberFilePicker { p ->
        Store.api().upload("/api/attachment/upload", mapOf("id" to uuid), "document", p.name, p.bytes, p.mime)
        // A GPX/KML file also becomes the flight's track, as in the web logbook.
        if (p.name.lowercase().endsWith(".gpx") || p.name.lowercase().endsWith(".kml")) {
            val pts = parseTrack(p.bytes.decodeToString(), p.name)
            if (pts.isNotEmpty()) {
                Store.api().post("/api/logbook/track/$uuid", toJson(pts.map { listOf(it.first, it.second) }))
                Toast.show("Track log uploaded")
                onTrack()
            } else Toast.show("No coordinates found in track file")
        }
        load()
        Store.refreshAsync()
        Toast.show("Attachment uploaded")
    }
    Section("Attachments", action = { IconButton({ pick("*/*") }) { Icon(Icons.Outlined.AttachFile, "Add attachment") } }) {
        if (items.isEmpty()) Text("No attachments", style = MaterialTheme.typography.bodySmall)
        items.forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Description, null, Modifier.size(18.dp))
                TextButton({
                    scope.act {
                        val full = Store.api().get("/api/attachment/${a.str("uuid")}")
                        openFile(ctx, a.str("document_name"), android.util.Base64.decode(full.str("document"), android.util.Base64.DEFAULT))
                    }
                }, Modifier.weight(1f)) { Text(a.str("document_name"), maxLines = 1) }
                IconButton({ toDelete = a }) { Icon(Icons.Outlined.Delete, "Delete attachment") }
            }
        }
    }
    toDelete?.let { a ->
        Confirm("Delete attachment", "Delete ${a.str("document_name")}?", onConfirm = {
            scope.act("Attachment deleted") { Store.api().delete("/api/attachment/${a.str("uuid")}"); load(); Store.refreshAsync() }
        }, onDismiss = { toDelete = null })
    }
}

@Composable
private fun FlightPersons(uuid: String) {
    val scope = rememberCoroutineScope()
    var persons by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var all by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var roles by remember { mutableStateOf<List<String>>(emptyList()) }
    var adding by remember { mutableStateOf(false) }
    suspend fun load() {
        persons = Store.api().get("/api/person/persons-for-log/$uuid").list.filterIsInstance<JsonObject>()
        all = Store.api().get("/api/person/list").list.filterIsInstance<JsonObject>()
        roles = Store.api().get("/api/person/roles").list.map { (it as? JsonPrimitive)?.content ?: "" }
    }
    LaunchedEffect(uuid) { runCatching { load() } }
    Section("Persons", action = { IconButton({ adding = true }) { Icon(Icons.Outlined.PersonAdd, "Add person") } }) {
        if (persons.isEmpty()) Text("No persons", style = MaterialTheme.typography.bodySmall)
        persons.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${personName(p)} — ${p.str("role")}", Modifier.weight(1f))
                IconButton({
                    scope.act("Person removed") {
                        Store.api().delete("/api/person/person-to-log", jsonOf("person_uuid" to p.str("uuid"), "log_uuid" to uuid)); load()
                    }
                }) { Icon(Icons.Outlined.PersonRemove, "Remove person") }
            }
        }
    }
    if (adding) {
        var person by remember { mutableStateOf("") }
        var role by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add person") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Select("Person", person, all.map { it.str("uuid") to personName(it) }, { person = it })
                    AutoInput("Role", role, roles, { role = it })
                }
            },
            confirmButton = {
                TextButton({
                    adding = false
                    scope.act("Person added to log record") {
                        Store.api().post("/api/person/person-to-log", jsonOf("person_uuid" to person, "log_uuid" to uuid, "role" to role)); load()
                    }
                }, enabled = person.isNotEmpty()) { Text("Save") }
            },
            dismissButton = { TextButton({ adding = false }) { Text("Cancel") } },
        )
    }
}

fun personName(p: JsonObject) = listOf(p.str("first_name"), p.str("middle_name"), p.str("last_name")).filter { it.isNotBlank() }.joinToString(" ")
