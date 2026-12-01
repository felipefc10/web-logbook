package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.engine.*
import pt.felipe.logbook.ui.*

private val PAGE = listOf(
    "logbook_rows" to "Logbook rows", "fill" to "Fill row", "left_margin" to "Left margin",
    "left_margin_a" to "Left margin (L)", "left_margin_b" to "Left margin (R)", "top_margin" to "Top margin",
    "body_row_height" to "Row height", "footer_row_height" to "Footer row height",
)
private val INT_FIELDS = PAGE.map { it.first }.toSet() + "time_fields_auto_format"

private val HEADERS = listOf(
    "date" to "Date", "departure" to "Departure header", "dep_place" to "Place", "dep_time" to "Time",
    "arrival" to "Arrival header", "arr_place" to "Place", "arr_time" to "Time", "aircraft" to "Aircraft header",
    "model" to "Type", "reg" to "Reg", "spt" to "Single pilot header", "se" to "SE", "me" to "ME", "mcc" to "MCC time",
    "total" to "Total time", "pic_name" to "PIC name", "landings" to "Landings", "land_day" to "Day", "land_night" to "Night",
    "oct" to "Operational condition time", "night" to "Night", "ifr" to "IFR", "pft" to "Pilot function time",
    "pic" to "PIC", "cop" to "CoPilot", "dual" to "Dual", "instr" to "Instr", "fstd" to "FSTD", "sim_type" to "Type",
    "sim_time" to "Time", "remarks" to "Remarks",
)

private class PdfCol(val field: String, val label: String)

/** The PDF table's columns in upstream's default order (PDFPageLayout.jsx). */
private fun pdfColumns(settings: JsonObject, format: String): List<PdfCol> {
    val h = { id: String -> settings.str("headers.$id") }
    val custom = Store.customFields.value
    fun key(cat: String): String {
        val c = cat.trim().lowercase()
        fun check(k: String) = c == k || c == Store.fieldName(k).lowercase()
        return when {
            check("departure") -> "departure"; check("arrival") -> "arrival"; check("aircraft") -> "aircraft"
            check("spt") || c == "single pilot" || c == "single pilot time" -> "spt"
            check("mcc") || c == "multi pilot time" -> "mcc"; check("total") || c == "total time" -> "total"
            check("landings") -> "landings"; check("oct") || c == "operational condition time" -> "oct"
            check("pft") || c == "pilot function time" -> "pft"; check("fstd") || c == "fstd session" -> "fstd"
            check("remarks") || c == "remarks and endorsements" -> "remarks"
            else -> ""
        }
    }
    fun cat(f: JsonObject) = f.str("pdf_category").ifEmpty { f.str("category") }
    fun customs(k: String) = custom.filter { key(cat(it)) == k }.map { PdfCol("custom_fields.${it.str("uuid")}", it.str("pdf_header").ifEmpty { it.str("name") }) }
    val takeoff = custom.filter { cat(it).lowercase().replace(Regex("[- ]"), "") in setOf("takeoff", "takeoffs") }
        .map { PdfCol("custom_fields.${it.str("uuid")}", it.str("pdf_header").ifEmpty { it.str("name") }) }
    val other = custom.filter { key(cat(it)).isEmpty() && cat(it).lowercase().replace(Regex("[- ]"), "") !in setOf("takeoff", "takeoffs") }
        .map { PdfCol("custom_fields.${it.str("uuid")}", it.str("pdf_header").ifEmpty { it.str("name") }) }
    return buildList {
        add(PdfCol("date", h("date")))
        add(PdfCol("dep_place", h("dep_place"))); add(PdfCol("dep_time", h("dep_time"))); addAll(customs("departure"))
        add(PdfCol("arr_place", h("arr_place"))); add(PdfCol("arr_time", h("arr_time"))); addAll(customs("arrival"))
        add(PdfCol("model", h("model"))); add(PdfCol("reg", h("reg"))); addAll(customs("aircraft"))
        add(PdfCol("se", h("se"))); add(PdfCol("me", h("me"))); addAll(customs("spt"))
        add(PdfCol("mcc", h("mcc"))); addAll(customs("mcc"))
        add(PdfCol("total", h("total"))); addAll(customs("total"))
        add(PdfCol("pic_name", h("pic_name"))); addAll(takeoff)
        add(PdfCol("land_day", h("land_day"))); add(PdfCol("land_night", h("land_night"))); addAll(customs("landings"))
        if (format == "A5") add(PdfCol("PAGE_DIVIDER", "— Page split (left | right) —"))
        add(PdfCol("night", h("night"))); add(PdfCol("ifr", h("ifr"))); addAll(customs("oct"))
        add(PdfCol("pic", h("pic"))); add(PdfCol("cop", h("cop"))); add(PdfCol("dual", h("dual"))); add(PdfCol("instr", h("instr"))); addAll(customs("pft"))
        add(PdfCol("sim_type", h("sim_type"))); add(PdfCol("sim_time", h("sim_time"))); addAll(customs("fstd"))
        addAll(other)
        add(PdfCol("remarks", h("remarks"))); addAll(customs("remarks"))
    }
}

@Composable
fun ExportScreen(format: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val stored by Store.settings.collectAsState()
    val key = if (format == "A4") "export_a4" else "export_a5"
    var s by remember(stored, format) { mutableStateOf(stored.obj(key)) }
    var exporting by remember { mutableStateOf(false) }
    fun set(path: String, v: Any) { s = s.with(path, toJson(v)) }

    fun export(share: Boolean) = scope.act {
        exporting = true
        try {
            val pdf = Store.api().bytes("/api/export/$format")
            openFile(ctx, "logbook-${format.lowercase()}-${pt.felipe.logbook.data.today()}.pdf", pdf, share)
        } finally { exporting = false }
    }

    Page("PDF $format", actions = {
        IconButton({ export(true) }, enabled = !exporting) { Icon(Icons.Outlined.Share, "Share PDF") }
        IconButton({
            scope.act("Settings saved") {
                var body = s
                INT_FIELDS.forEach { f -> body = body.with(f, (s.str(f).toDoubleOrNull() ?: 0.0).toInt()) }
                body = body.with("table_profile.table_column_widths", JsonObject(s.obj("table_profile.table_column_widths")
                    .filterValues { (it as? JsonPrimitive)?.content?.toDoubleOrNull() != null }))
                body = body.with("columns", JsonObject((1..23).associate { "col$it" to JsonPrimitive(s.double("columns.col$it")) }))
                Store.api().put("/api/settings/export/$format", body)
                Store.refresh()
            }
        }) { Icon(Icons.Outlined.Save, "Save settings") }
    }) {
        Button({ export(false) }, enabled = !exporting, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.PictureAsPdf, null); Spacer(Modifier.width(8.dp))
            Text(if (exporting) "Making the PDF…" else "Export logbook to PDF $format")
        }
        if (exporting) LinearProgressIndicator(Modifier.fillMaxWidth())

        Section("$format page settings", action = {
            TextButton({ scope.act("Defaults restored, save to keep them") { s = Store.api().get("/api/settings/export/defaults/$format") as JsonObject } }) { Text("Restore defaults") }
        }) {
            val fields = PAGE.filter { (id, _) ->
                when (id) { "left_margin" -> format == "A4"; "left_margin_a", "left_margin_b" -> format == "A5"; else -> true }
            }
            fields.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (id, label) ->
                        TextInput(label, s.str(id), { set(id, it.filter { c -> c.isDigit() || c == '.' }) }, Modifier.weight(1f), keyboard = KeyboardType.Decimal)
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            TextInput("Page breaks", s.str("page_breaks"), { set("page_breaks", it) }, placeholder = "X,Y,Z")
        }
        Section("$format other settings") {
            SwitchRow("Replace SE and ME with ✓ for single pilot time (Part FCL.050)", s.bool("replace_sp_time"), { set("replace_sp_time", it) })
            SwitchRow("Include signature", s.bool("include_signature"), { set("include_signature", it) })
            SwitchRow("Extended format (date column in FSTD section, as Part FCL.050)", s.bool("is_extended"), { set("is_extended", it) })
            Select("Time fields format", s.int("time_fields_auto_format").toString(),
                listOf("0" to "As in settings", "1" to "HH:MM", "2" to "H:MM", "3" to "Decimal"), { set("time_fields_auto_format", it.toInt()) })
            Select("Date fields format", s.str("date_fields_format"),
                listOf("" to "As in settings", "DD/MM/YYYY" to "DD/MM/YYYY", "MM/DD/YYYY" to "MM/DD/YYYY", "YYYY-MM-DD" to "YYYY-MM-DD", "DD.MM.YYYY" to "DD.MM.YYYY"),
                { set("date_fields_format", it) })
            TextInput("Custom title", s.str("custom_title"), { set("custom_title", it) })
        }
        Section("$format headers") {
            HEADERS.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (id, label) -> TextInput(label, s.str("headers.$id"), { set("headers.$id", it) }, Modifier.weight(1f)) }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        PdfTableLayout(s, format) { s = it }
        Spacer(Modifier.height(48.dp))
    }
}

/** Visible columns in order (move up/down, hide) with optional widths; hidden ones can be added back. */
@Composable
private fun PdfTableLayout(s: JsonObject, format: String, onChange: (JsonObject) -> Unit) {
    val all = remember(s.obj("headers"), Store.customFields.value, format) { pdfColumns(s, format) }
    val byField = all.associateBy { it.field }
    val saved = s.arr("table_profile.table_columns").map { (it as JsonPrimitive).content }
    val hidden = s.arr("table_profile.table_hidden_columns").map { (it as JsonPrimitive).content }.toSet()
    val visible = buildList {
        saved.filter { it in byField && it !in hidden }.forEach { add(byField.getValue(it)) }
        all.forEach { c -> if (none { it.field == c.field } && c.field !in hidden && !c.field.startsWith("custom_fields.")) add(c) }
    }
    val available = all.filter { c -> visible.none { it.field == c.field } }
    fun save(order: List<String>, hide: Set<String>) {
        onChange(s.with("table_profile.table_columns", JsonArray(order.map { JsonPrimitive(it) }))
            .with("table_profile.table_hidden_columns", JsonArray(hide.map { JsonPrimitive(it) })))
    }
    Section("$format table layout") {
        visible.forEachIndexed { i, c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.label.ifBlank { c.field }, Modifier.weight(1f))
                if (c.field != "PAGE_DIVIDER") OutlinedTextField(
                    s.str("table_profile.table_column_widths.${c.field}"),
                    { v -> onChange(s.with("table_profile.table_column_widths.${c.field}", v.toDoubleOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(""))) },
                    Modifier.width(80.dp), placeholder = { Text("width") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                IconButton({ if (i > 0) save(visible.map { it.field }.toMutableList().apply { add(i - 1, removeAt(i)) }, hidden) }, enabled = i > 0) {
                    Icon(Icons.Outlined.KeyboardArrowUp, "Move up")
                }
                IconButton({ if (i < visible.lastIndex) save(visible.map { it.field }.toMutableList().apply { add(i + 1, removeAt(i)) }, hidden) }, enabled = i < visible.lastIndex) {
                    Icon(Icons.Outlined.KeyboardArrowDown, "Move down")
                }
                if (c.field != "PAGE_DIVIDER") IconButton({ save(visible.map { it.field } - c.field, hidden + c.field) }) { Icon(Icons.Outlined.VisibilityOff, "Hide") }
            }
        }
        if (available.isNotEmpty()) {
            Text("Hidden columns", style = MaterialTheme.typography.labelLarge)
            available.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.label.ifBlank { c.field }, Modifier.weight(1f))
                    IconButton({ save(visible.map { it.field } + c.field, hidden - c.field) }) { Icon(Icons.Outlined.Add, "Show") }
                }
            }
        }
    }
}
