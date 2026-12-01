package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.data.formatDate
import pt.felipe.logbook.engine.*
import pt.felipe.logbook.ui.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Days until a license expires (negative = expired), null when it has no end date. */
fun daysLeft(l: JsonObject): Long? = runCatching { ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(l.str("valid_until"))) }.getOrNull()

@Composable
fun LicensingScreen() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val settings by Store.settings.collectAsState()
    var list by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    LaunchedEffect(Unit) { scope.act { list = Store.api().get("/api/licensing/list").list.filterIsInstance<JsonObject>() } }
    val warn = settings.int("licenses_expiration.warning_period").let { if (it == 0) 90 else it }

    Page("Licensing", fab = { FloatingActionButton({ nav.go("license/new") }) { Icon(Icons.Outlined.Add, "New license") } }) {
        if (list.isEmpty()) Text("No licenses yet.")
        list.groupBy { it.str("category") }.toSortedMap().forEach { (cat, items) ->
            Section(cat.ifBlank { "Other" }) {
                items.sortedBy { it.str("name") }.forEach { l ->
                    val left = daysLeft(l)
                    val (status, color) = when {
                        left == null -> "" to MaterialTheme.colorScheme.onSurface
                        left < 0 -> "Expired" to MaterialTheme.colorScheme.error
                        left <= warn -> "Expires in $left days" to Color(0xFFB26A00)
                        else -> "Valid" to Color(0xFF1F7A1F)
                    }
                    Row(Modifier.fillMaxWidth().clickable { nav.go("license/${l.str("uuid")}") }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(l.str("name"))
                            Text(listOf(l.str("number"), l.str("valid_until").takeIf { it.isNotBlank() }?.let { "until " + formatDate(it, Store.dateFormat) })
                                .filter { !it.isNullOrBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        }
                        if (l.str("document_name").isNotBlank()) Icon(Icons.Outlined.AttachFile, "Has document", Modifier.size(18.dp))
                        Text(status, color = color, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun LicenseScreen(id: String) {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var l by remember(id) { mutableStateOf<JsonObject?>(if (id == "new") jsonOf("uuid" to "new", "category" to "", "name" to "", "number" to "",
        "issued" to "", "valid_from" to "", "valid_until" to "", "remarks" to "", "document_name" to "") else null) }
    var file by remember { mutableStateOf<Picked?>(null) }
    var categories by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        scope.act {
            categories = Store.api().get("/api/licensing/list").list.map { it.str("category") }.filter { it.isNotBlank() }.distinct().sorted()
            if (id != "new") l = Store.api().get("/api/licensing/$id") as JsonObject
        }
    }
    val pick = rememberFilePicker { file = it }
    val lic = l ?: run { Page("License", back = true) { LinearProgressIndicator(Modifier.fillMaxWidth()) }; return }
    fun set(p: String, v: String) { l = lic.with(p, v) }

    Page(if (lic.str("uuid") == "new") "New license" else "License", back = true, actions = {
        IconButton({
            if (lic.str("category").isBlank() || lic.str("name").isBlank()) { Toast.show("License Category and Name should not be empty"); return@IconButton }
            scope.act("License record saved") {
                val fields = listOf("uuid", "number", "name", "issued", "valid_from", "category", "valid_until", "remarks")
                    .associateWith { lic.str(it) } + ("document_name" to (file?.name ?: lic.str("document_name")))
                val f = file
                val res = if (lic.str("uuid") == "new") Store.api().upload("/api/licensing/new", fields, "document", f?.name, f?.bytes, f?.mime ?: "application/octet-stream")
                else Store.api().upload("/api/licensing/${lic.str("uuid")}", fields, "document", f?.name, f?.bytes, f?.mime ?: "application/octet-stream", method = "PUT")
                if (lic.str("uuid") == "new") { nav.controller.popBackStack(); nav.go("license/${res.str("data")}") }
                file = null
            }
        }) { Icon(Icons.Outlined.Save, "Save") }
        if (lic.str("uuid") != "new") IconButton({ confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete") }
    }) {
        Section("License") {
            AutoInput("Category", lic.str("category"), categories, { set("category", it) })
            TextInput("Name", lic.str("name"), { set("name", it) })
            TextInput("Number", lic.str("number"), { set("number", it) })
            DateInput("Issued", lic.str("issued"), Store.dateFormat, { set("issued", it) }, clearable = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateInput("Valid from", lic.str("valid_from"), Store.dateFormat, { set("valid_from", it) }, Modifier.weight(1f), clearable = true)
                DateInput("Valid until", lic.str("valid_until"), Store.dateFormat, { set("valid_until", it) }, Modifier.weight(1f), clearable = true)
            }
            TextInput("Remarks", lic.str("remarks"), { set("remarks", it) }, singleLine = false, minLines = 2)
        }
        Section("Document", action = { IconButton({ pick("*/*") }) { Icon(Icons.Outlined.UploadFile, "Choose document") } }) {
            val name = file?.name ?: lic.str("document_name")
            if (name.isBlank()) Text("No document", style = MaterialTheme.typography.bodySmall)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({
                    scope.act {
                        val bytes = file?.bytes ?: android.util.Base64.decode(lic.str("document"), android.util.Base64.DEFAULT)
                        openFile(ctx, name, bytes)
                    }
                }, Modifier.weight(1f)) { Text(name + if (file != null) " (not saved yet)" else "") }
                if (file == null && lic.str("uuid") != "new") IconButton({
                    scope.act("Attachment removed") {
                        Store.api().delete("/api/licensing/${lic.str("uuid")}/attachment")
                        l = Store.api().get("/api/licensing/${lic.str("uuid")}") as JsonObject
                    }
                }) { Icon(Icons.Outlined.Delete, "Remove document") }
            }
        }
    }
    if (confirmDelete) Confirm("Delete license", "Delete ${lic.str("name")}?", onConfirm = {
        scope.act("License record deleted") { Store.api().delete("/api/licensing/${lic.str("uuid")}"); nav.back() }
    }, onDismiss = { confirmDelete = false })
}
