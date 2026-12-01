package pt.felipe.logbook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import pt.felipe.logbook.data.formatDate
import pt.felipe.logbook.data.formatTime
import pt.felipe.logbook.data.maskTimeInput
import pt.felipe.logbook.data.parseTime
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** A text field that reports when the owner leaves it, like the web UI's onBlur. */
@Composable
fun TextInput(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    upper: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    placeholder: String? = null,
    onLeave: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    minLines: Int = 1,
    enabled: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        enabled = enabled,
        onValueChange = { onChange(if (upper) it.uppercase() else it) },
        label = { FieldLabel(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = singleLine,
        minLines = minLines,
        trailingIcon = trailing,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard,
            capitalization = if (upper) KeyboardCapitalization.Characters else KeyboardCapitalization.Sentences,
        ),
        modifier = modifier.fillMaxWidth().onFocusChanged {
            if (focused && !it.isFocused) onLeave?.invoke()
            focused = it.isFocused
        },
    )
}

/** Flight time in minutes, typed and shown in the owner's format; the Σ button copies the total. */
@Composable
fun TimeInput(label: String, minutes: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier, total: Int? = null, format: Int = 1) {
    var text by remember { mutableStateOf(formatTime(minutes, format)) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(minutes, format) { if (!focused) text = formatTime(minutes, format) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = maskTimeInput(it, format)
            onChange(parseTime(text, format))
        },
        label = { FieldLabel(label) },
        placeholder = { Text(if (format == 3) "0.0" else "H:MM") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (format == 3) KeyboardType.Decimal else KeyboardType.Number),
        trailingIcon = if (focused && total != null && total > 0 && minutes != total) ({
            IconButton({ text = formatTime(total, format); onChange(total) }, Modifier.size(32.dp)) {
                Icon(Icons.Outlined.Functions, "Copy total time", Modifier.size(18.dp))
            }
        }) else null,
        modifier = modifier.fillMaxWidth().onFocusChanged {
            if (focused && !it.isFocused) text = formatTime(parseTime(text, format), format)
            focused = it.isFocused
        },
    )
}

/** HHMM clock time (departure/arrival); onLeave fires when the value changed. */
@Composable
fun ClockInput(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, onLeave: (() -> Unit)? = null) {
    var start by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(4)) },
        label = { FieldLabel(label) },
        placeholder = { Text("HHMM") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier.fillMaxWidth().onFocusChanged {
            if (it.isFocused && !focused) start = value
            if (focused && !it.isFocused && value != start) onLeave?.invoke()
            focused = it.isFocused
        },
    )
}

@Composable
fun NumberInput(label: String, value: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    TextInput(label, if (value == 0) "" else value.toString(), { onChange(it.filter(Char::isDigit).take(4).toIntOrNull() ?: 0) },
        modifier, keyboard = KeyboardType.Number)
}

/** Free text with suggestions from earlier entries (aircraft, places, names). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoInput(
    label: String,
    value: String,
    options: List<String>,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    upper: Boolean = false,
    onLeave: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val matches = remember(value, options) {
        options.filter { it.isNotBlank() && it != value && it.contains(value, ignoreCase = true) }.take(8)
    }
    ExposedDropdownMenuBox(expanded = expanded && matches.isNotEmpty(), onExpandedChange = { expanded = it }, modifier = modifier) {
        TextInput(label, value, { onChange(it); expanded = true }, Modifier.menuAnchor(MenuAnchorType.PrimaryEditable),
            upper = upper, onLeave = onLeave, trailing = trailing)
        ExposedDropdownMenu(expanded = expanded && matches.isNotEmpty(), onDismissRequest = { expanded = false }) {
            matches.forEach { m ->
                DropdownMenuItem(text = { Text(m) }, onClick = { onChange(m); expanded = false; onLeave?.invoke() })
            }
        }
    }
}

/** A choice from a fixed list: pairs of value to label. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Select(label: String, value: String, options: List<Pair<String, String>>, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == value }?.second ?: value,
            onValueChange = {},
            readOnly = true,
            label = { FieldLabel(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (v, l) -> DropdownMenuItem(text = { Text(l) }, onClick = { onChange(v); expanded = false }) }
        }
    }
}

/** ISO date (YYYY-MM-DD) shown in the owner's date format, picked from a calendar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateInput(label: String, iso: String, dateFormat: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, clearable: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = if (iso.isBlank()) "" else formatDate(iso, dateFormat),
        onValueChange = {},
        readOnly = true,
        label = { FieldLabel(label) },
        trailingIcon = {
            Row {
                if (clearable && iso.isNotBlank()) IconButton({ onChange("") }) { Icon(Icons.Outlined.Close, "Clear") }
                IconButton({ open = true }) { Icon(Icons.Outlined.CalendarMonth, "Pick date") }
            }
        },
        modifier = modifier.fillMaxWidth(),
    )
    if (open) {
        val initial = runCatching { LocalDate.parse(iso) }.getOrDefault(LocalDate.now())
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton({
                    state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ open = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

/** Comma-separated tags as chips, with suggestions from tags used before. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagsInput(label: String, value: String, options: List<String>, onChange: (String) -> Unit) {
    val tags = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    var draft by remember { mutableStateOf("") }
    androidx.compose.foundation.layout.Column {
        AutoInput(label, draft, options.filter { it !in tags }, { v ->
            if (v.endsWith(",")) {
                val t = v.dropLast(1).trim()
                if (t.isNotEmpty() && t !in tags) onChange((tags + t).joinToString(","))
                draft = ""
            } else draft = v
        }, onLeave = {
            val t = draft.trim()
            if (t.isNotEmpty() && t !in tags) onChange((tags + t).joinToString(","))
            draft = ""
        })
        if (tags.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tags.forEach { t ->
                InputChip(selected = false, onClick = {}, label = { Text(t) },
                    trailingIcon = {
                        Icon(Icons.Outlined.Close, "Remove", Modifier.size(16.dp).clickable { onChange((tags - t).joinToString(",")) })
                    })
            }
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange)
    }
}

/** Confirmation dialog for deletes and other irreversible steps. */
@Composable
fun Confirm(title: String, text: String, confirm: String = "Delete", onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Field label on one line, cut with "…" rather than at a word ("Departure Place" in a narrow box). */
@Composable
private fun FieldLabel(text: String) = Text(text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
