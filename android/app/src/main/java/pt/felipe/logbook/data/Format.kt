package pt.felipe.logbook.data

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.roundToInt

// Ports of upstream's app/ui/src/util/helpers.jsx, so times read and parse
// exactly as in the web logbook.

/** Minutes as text. format 1 = HH:MM, 2 (or 0) = H:MM, 3 = decimal hours. */
fun formatTime(minutes: Int, format: Int = 1, formatZero: Boolean = false): String {
    if (minutes < 0) return ""
    if (minutes == 0 && !formatZero) return ""
    if (format == 3) return "%.1f".format(java.util.Locale.US, minutes / 60.0)
    val h = minutes / 60
    val m = minutes % 60
    return if (format == 1) "%02d:%02d".format(h, m) else "%d:%02d".format(h, m)
}

/** User input to minutes: "1:30", "1.5"/"1,5" (or any input in decimal mode), or raw minutes. */
fun parseTime(input: String?, format: Int = 1): Int {
    val s = input?.trim().orEmpty()
    if (s.isEmpty()) return 0
    if (':' in s) {
        val p = s.split(':')
        return max(0, (p[0].toIntOrNull() ?: 0) * 60 + (p.getOrNull(1)?.toIntOrNull() ?: 0))
    }
    if (format == 3 || '.' in s || ',' in s) {
        val h = s.replace(',', '.').toDoubleOrNull() ?: return 0
        return max(0, (h * 60).roundToInt())
    }
    return max(0, s.toIntOrNull() ?: 0)
}

/** What the time field shows while typing: digits only, colon before the last two. */
fun maskTimeInput(raw: String, format: Int): String {
    if (format == 3) {
        var v = raw.replace(',', '.').filter { it.isDigit() || it == '.' }
        val parts = v.split('.')
        if (parts.size > 2) v = parts[0] + "." + parts.drop(1).joinToString("")
        return v.take(5)
    }
    val d = raw.filter { it.isDigit() }.take(4)
    return if (d.length > 2) d.dropLast(2) + ":" + d.takeLast(2) else d
}

/** Block time from HHMM departure and arrival; an earlier arrival is the next day. Anything else is null. */
fun blockMinutes(dep: String, arr: String): Int? {
    fun hhmm(t: String): Int? {
        if (t.length != 4 || !t.all(Char::isDigit)) return null
        val h = t.take(2).toInt(); val m = t.drop(2).toInt()
        return if (h < 24 && m < 60) h * 60 + m else null
    }
    val d = hhmm(dep) ?: return null
    val a = hhmm(arr) ?: return null
    return (a - d + 1440) % 1440
}

/** Upstream's dayjs date formats (DD/MM/YYYY etc.) as java.time patterns. */
fun datePattern(dayjs: String): DateTimeFormatter =
    DateTimeFormatter.ofPattern(dayjs.ifBlank { "DD/MM/YYYY" }.replace("DD", "dd").replace("YYYY", "yyyy").replace("YY", "yy"))

fun formatDate(iso: String, dayjs: String): String =
    runCatching { LocalDate.parse(iso).format(datePattern(dayjs)) }.getOrDefault(iso)

fun today(): String = LocalDate.now().toString()
