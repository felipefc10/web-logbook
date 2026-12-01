package pt.felipe.logbook.data

import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.engine.double
import pt.felipe.logbook.engine.int
import pt.felipe.logbook.engine.str
import java.time.LocalDate

// Ports of upstream's getStats / getTotalsByMonthAndYear / getTotalsByAircraft
// (app/ui/src/util/helpers.jsx): the web logbook builds its stats in the browser.

val STAT_TIMES = TIME_KEYS + "cc_time"

class Totals(val key: String) {
    val time = STAT_TIMES.associateWith { 0 }.toMutableMap()
    var landDay = 0
    var landNight = 0
    var sim = 0
    var distance = 0.0
    val custom = mutableMapOf<String, Double>()

    fun add(f: JsonObject, fields: List<JsonObject>) {
        STAT_TIMES.forEach { time[it] = time.getValue(it) + f.int("time.$it") }
        landDay += f.int("landings.day"); landNight += f.int("landings.night")
        sim += f.int("sim.time"); distance += f.double("distance")
        val cf = customFieldsOf(f)
        fields.filter { it.str("stats_function") != "none" }.forEach { field ->
            val v = cf.str(field.str("uuid"))
            if (v.isNotEmpty()) custom[field.str("uuid")] = (custom[field.str("uuid")] ?: 0.0) + when (field.str("type")) {
                "duration" -> v.toIntOrNull()?.toDouble() ?: 0.0
                "number" -> v.toDoubleOrNull() ?: 0.0
                else -> 1.0
            }
        }
    }
}

class Summary(
    val totals: Totals, val flights: Int, val simSessions: Int, val airports: Int, val routes: Int,
    val countries: Int, val aircraftRegs: Int, val aircraftModels: Int,
)

fun summary(flights: List<JsonObject>, countryOf: (String) -> String?, enroute: (JsonObject) -> List<String>, fields: List<JsonObject>): Summary {
    val airports = mutableSetOf<String>(); val routes = mutableSetOf<String>(); val regs = mutableSetOf<String>()
    val models = mutableSetOf<String>(); val countries = mutableSetOf<String>()
    var n = 0; var sims = 0
    val t = Totals("all")
    flights.forEach { f ->
        val d = f.str("departure.place"); val a = f.str("arrival.place"); val e = enroute(f)
        listOf(d, a).filter { it.isNotEmpty() }.forEach { airports += it }
        airports += e
        if (f.str("aircraft.reg_name").isNotEmpty()) regs += f.str("aircraft.reg_name")
        if (f.str("aircraft.model").isNotEmpty()) models += f.str("aircraft.model")
        if (d.isNotEmpty() && a.isNotEmpty()) {
            routes += if (e.isNotEmpty()) "$d-${e.joinToString("-")}-$a" else "$d-$a"
            n++
        }
        if (f.str("sim.type").isNotEmpty()) sims++
        (listOf(d, a) + e).filter { it.isNotEmpty() }.forEach { code -> countryOf(code)?.let { countries += it } }
        t.add(f, fields)
    }
    return Summary(t, n, sims, airports.size, routes.size, countries.size, regs.size, models.size)
}

/** Month buckets, newest year first and months in order within a year. */
fun totalsByMonth(flights: List<JsonObject>, fields: List<JsonObject>): List<Pair<String, Totals>> {
    val m = sortedMapOf<String, Totals>()
    flights.forEach { f ->
        val key = runCatching { LocalDate.parse(f.str("date")).toString().take(7) }.getOrNull() ?: return@forEach
        m.getOrPut(key) { Totals(key) }.add(f, fields)
    }
    return m.entries.sortedWith(compareByDescending<Map.Entry<String, Totals>> { it.key.take(4) }.thenBy { it.key }).map { it.key to it.value }
}

/** Totals per aircraft type, or per category when byCategory (type categories plus custom aircraft categories). */
fun totalsByAircraft(flights: List<JsonObject>, byCategory: Boolean, models: List<JsonObject>, aircrafts: List<JsonObject>, fields: List<JsonObject>): List<Totals> {
    val modelCats = if (byCategory) models.associate { it.str("model") to it.str("category").split(',').map(String::trim) } else emptyMap()
    val acByReg = aircrafts.associateBy { it.str("reg") }
    val acc = mutableMapOf<String, Totals>()
    flights.forEach { f ->
        val type = f.str("aircraft.model")
        val keys: List<String> = if (type.isNotEmpty()) {
            if (byCategory) {
                val base = modelCats[type] ?: listOf(type)
                val extra = acByReg[f.str("aircraft.reg_name")]?.str("category")?.split(',')?.map(String::trim)?.filter { it.isNotEmpty() } ?: emptyList()
                (base + extra).distinct()
            } else listOf(type)
        } else {
            val sim = f.str("sim.type")
            if (sim.isNotEmpty() && (models.any { it.str("model") == sim } || modelCats.values.any { sim in it }))
                if (byCategory) modelCats[sim] ?: listOf(sim) else listOf(sim)
            else listOf("Simulator")
        }
        keys.forEach { k -> acc.getOrPut(k) { Totals(k) }.add(f, fields) }
    }
    return acc.values.sortedBy { it.key.lowercase() }
}

/** Upstream's quick date ranges for the stats filters. */
fun quickRanges(today: LocalDate = LocalDate.now()): List<Triple<String, LocalDate, LocalDate>> = listOf(
    Triple("Last 7 days", today.minusDays(7), today),
    Triple("Last 30 days", today.minusDays(30), today),
    Triple("Last 90 days", today.minusDays(90), today),
    Triple("This Month", today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth())),
    today.minusMonths(1).let { Triple("Last Month", it.withDayOfMonth(1), it.withDayOfMonth(it.lengthOfMonth())) },
    Triple("Last 3 Months", today.minusMonths(3).withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth())),
    Triple("This Year - ${today.year}", LocalDate.of(today.year, 1, 1), LocalDate.of(today.year, 12, 31)),
    Triple("Last Year - ${today.year - 1}", LocalDate.of(today.year - 1, 1, 1), LocalDate.of(today.year - 1, 12, 31)),
    Triple("Year - ${today.year - 2}", LocalDate.of(today.year - 2, 1, 1), LocalDate.of(today.year - 2, 12, 31)),
    Triple("All Time", LocalDate.of(1903, 12, 17), today),
)
