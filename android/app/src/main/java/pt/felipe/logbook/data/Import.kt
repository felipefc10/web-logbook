package pt.felipe.logbook.data

import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.engine.jsonOf
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

// Ports of upstream's Import/helpers.jsx and MapFieldsDialog field list.

/** Target field, its label and the CSV header it maps to by default (web logbook export, LEON). */
val IMPORT_FIELDS = listOf(
    Triple("date", "Date", listOf("Date", "flightDate")),
    Triple("departure_place", "Departure Place", listOf("Departure Place", "from")),
    Triple("departure_time", "Departure Time", listOf("Departure Time", "actualDepartureTime")),
    Triple("arrival_place", "Arrival Place", listOf("Arrival Place", "to")),
    Triple("arrival_time", "Arrival Time", listOf("Arrival Time", "actualArrivalTime")),
    Triple("aircraft_model", "Aircraft Model", listOf("Aircraft Model", "selectedAircraftType")),
    Triple("aircraft_reg_name", "Aircraft Reg Name", listOf("Aircraft Reg", "selectedAircraftID")),
    Triple("se_time", "SE Time", listOf("Time SE")),
    Triple("me_time", "ME Time", listOf("Time ME")),
    Triple("mcc_time", "MCC Time", listOf("Time MCC", "multiPilot")),
    Triple("total_time", "Total Time", listOf("Time Total", "totalTime")),
    Triple("night_time", "Night Time", listOf("Time Night", "night")),
    Triple("ifr_time", "IFR Time", listOf("Time IFR", "ifr")),
    Triple("pic_time", "PIC Time", listOf("Time PIC", "pic")),
    Triple("co_pilot_time", "Co Pilot Time", listOf("Time CoPilot", "sic")),
    Triple("dual_time", "Dual Time", listOf("Time Dual", "dualReceived")),
    Triple("instructor_time", "Instructor Time", listOf("Time Instructor", "dualGiven")),
    Triple("landings_day", "Landings Day", listOf("Landings Day", "dayLandings")),
    Triple("landings_night", "Landings Night", listOf("Landings Night", "nightLandings")),
    Triple("sim_type", "Sim Type", listOf("SIM Type")),
    Triple("sim_time", "Sim Time", listOf("SIM Time")),
    Triple("pic_name", "PIC Name", listOf("PIC Name", "selectedCrewCommander")),
    Triple("remarks", "Remarks", listOf("Remarks")),
    Triple("tags", "Tags", listOf("Tags")),
)

/** RFC 4180 CSV: quoted fields, doubled quotes, newlines inside quotes; comma or semicolon. */
fun parseCsv(text: String): List<List<String>> {
    val s = text.removePrefix("﻿")
    val firstLine = s.lineSequence().firstOrNull().orEmpty()
    val sep = if (firstLine.count { it == ';' } > firstLine.count { it == ',' }) ';' else ','
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            quoted && c == '"' && s.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
            c == '"' -> quoted = !quoted
            !quoted && c == sep -> { row += cell.toString(); cell.clear() }
            !quoted && (c == '\n' || c == '\r') -> {
                if (c == '\r' && s.getOrNull(i + 1) == '\n') i++
                row += cell.toString(); cell.clear()
                if (row.any { it.isNotEmpty() }) rows += row
                row = mutableListOf()
            }
            else -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); if (row.any { it.isNotEmpty() }) rows += row }
    return rows
}

private val DATE_FORMATS = listOf("yyyy-MM-dd", "yyyy/MM/dd", "dd/MM/yyyy", "dd-MM-yyyy", "dd/MM/yy", "dd-MM-yy").map { DateTimeFormatter.ofPattern(it) }

fun importDate(v: String): String {
    val t = v.trim()
    if (t.isEmpty()) return ""
    for (f in DATE_FORMATS) runCatching { return LocalDate.parse(t, f).toString() }
    return t
}

fun importClock(v: String): String {
    if (v.isBlank()) return ""
    Regex("(\\d{1,2}):(\\d{2})").find(v)?.let { return it.groupValues[1].padStart(2, '0') + it.groupValues[2] }
    return v.filter(Char::isDigit).padStart(4, '0')
}

fun importDuration(v: String): Int {
    val t = v.trim()
    if (t.isEmpty()) return 0
    if (':' in t) {
        val m = Regex("^(\\d+):(\\d{2})$").find(t) ?: return 0
        val min = m.groupValues[2].toInt()
        return if (min >= 60) 0 else m.groupValues[1].toInt() * 60 + min
    }
    val d = t.toDoubleOrNull() ?: return 0
    return if (d < 0) 0 else (d * 60).roundToInt()
}

/** One CSV row as the flight record the import endpoint expects (upstream's marshallItem). */
fun importRecord(n: Int, get: (String) -> String): JsonObject = jsonOf(
    "uuid" to n.toString(), "record_number" to n,
    "date" to importDate(get("date")),
    "departure" to mapOf("place" to get("departure_place").uppercase(), "time" to importClock(get("departure_time"))),
    "arrival" to mapOf("place" to get("arrival_place").uppercase(), "time" to importClock(get("arrival_time"))),
    "aircraft" to mapOf("model" to get("aircraft_model"), "reg_name" to get("aircraft_reg_name")),
    "time" to TIME_KEYS.associateWith { importDuration(get(it)) },
    "landings" to mapOf("day" to (get("landings_day").trim().toIntOrNull() ?: 0), "night" to (get("landings_night").trim().toIntOrNull() ?: 0)),
    "sim" to mapOf("type" to get("sim_type"), "time" to importDuration(get("sim_time"))),
    "pic_name" to get("pic_name"), "remarks" to get("remarks"), "tags" to get("tags"),
    "custom_fields" to "{}",
)
