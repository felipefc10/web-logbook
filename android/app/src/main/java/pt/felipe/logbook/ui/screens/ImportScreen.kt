package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import pt.felipe.logbook.data.*
import pt.felipe.logbook.engine.jsonOf
import pt.felipe.logbook.engine.str
import pt.felipe.logbook.ui.*

/** CSV import, as upstream's Import page: open, map the columns, check, run. */
@Composable
fun ImportScreen() {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    var mapping by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var backup by remember { mutableStateOf(true) }
    var night by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val pick = rememberFilePicker { p ->
        name = p.name
        rows = parseCsv(p.bytes.decodeToString())
        val header = rows.firstOrNull().orEmpty().map { it.trim() }
        mapping = IMPORT_FIELDS.mapNotNull { (id, _, defaults) ->
            val i = header.indexOfFirst { h -> defaults.any { it.equals(h, true) } || h.equals(id, true) }
            if (i >= 0) id to i else null
        }.toMap()
        result = ""
    }
    val header = rows.firstOrNull().orEmpty()
    val data = rows.drop(1)
    val records = remember(rows, mapping) {
        data.mapIndexed { i, r -> importRecord(i + 1) { id -> mapping[id]?.let { r.getOrNull(it) }.orEmpty() } }
    }

    Page("Import") {
        Section("CSV file", action = { IconButton({ pick("*/*") }) { Icon(Icons.Outlined.FileOpen, "Open CSV") } }) {
            Text(if (name.isEmpty()) "Open a CSV file exported from the web logbook or another logbook." else "$name · ${data.size} rows",
                style = MaterialTheme.typography.bodySmall)
        }
        if (header.isNotEmpty()) {
            Section("Map fields") {
                IMPORT_FIELDS.forEach { (id, label, _) ->
                    Select(label, mapping[id]?.toString() ?: "", listOf("" to "—") + header.mapIndexed { i, h -> i.toString() to h },
                        { v -> mapping = if (v.isEmpty()) mapping - id else mapping + (id to v.toInt()) })
                }
            }
            Section("Preview") {
                records.take(5).forEach { r ->
                    Text("${r.str("date")} ${r.str("departure.place")}-${r.str("arrival.place")} ${r.str("aircraft.model")} ${r.str("aircraft.reg_name")} " +
                        formatTime(r.str("time.total_time").toIntOrNull() ?: 0, Store.timeFormat), style = MaterialTheme.typography.bodySmall)
                }
            }
            Section("Options") {
                SwitchRow("Back up the database first", backup, { backup = it })
                SwitchRow("Recalculate night time", night, { night = it })
                Button({ confirm = true }, enabled = !running && records.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    Text(if (running) "Importing…" else "Import ${records.size} records")
                }
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (result.isNotEmpty()) Text(result)
            }
        }
    }
    if (confirm) Confirm("Import", "Add ${records.size} records to the logbook?", confirm = "Import", onConfirm = {
        scope.act {
            running = true
            try {
                val body = jsonOf("options" to mapOf("backup" to backup, "recalculate_night_time" to night, "create_persons" to false),
                    "data" to JsonArray(records))
                // The engine streams progress as JSON lines; the last one is the result.
                val out = Store.api().bytes("/api/import/run", "POST", body).decodeToString()
                result = out.lines().filter { it.isNotBlank() }.lastOrNull()
                    ?.let { runCatching { pt.felipe.logbook.engine.Api.json.parseToJsonElement(it).str("message") }.getOrNull() } ?: "Done"
                Store.refresh()
            } finally { running = false }
        }
    }, onDismiss = { confirm = false })
}
