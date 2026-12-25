package pt.felipe.logbook.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.engine.Api
import pt.felipe.logbook.engine.at
import pt.felipe.logbook.engine.int
import pt.felipe.logbook.engine.str
import java.time.LocalDate
import java.time.LocalDateTime

// A port of upstream's app/ui/src/components/Currency/helpers.jsx: the web
// logbook computes currency in the browser, so the app computes it the same way.

class SubResult(val metric: String, val comparison: String, val current: Int, val target: Int, val meets: Boolean, val percent: Double)
class CurrencyResult(val current: Int, val meets: Boolean, val mainMeets: Boolean, val subs: List<SubResult>)

fun isTimeMetric(metric: String, value: Int) = if ("time" in metric) value * 60 else value

private fun date(f: JsonObject): LocalDate? = runCatching { LocalDate.parse(f.str("date")) }.getOrNull()

/** Start of the window; null = no limit (all time). */
private fun startOf(rule: JsonObject, now: LocalDateTime): LocalDateTime? {
    val v = rule.int("time_frame.value").toLong()
    return when (rule.str("time_frame.unit")) {
        "calendar_months" -> now.minusMonths(v).toLocalDate().withDayOfMonth(1).atStartOfDay()
        "calendar_years" -> LocalDate.of(now.year - (v.toInt() - 1), 1, 1).atStartOfDay()
        "since" -> runCatching { LocalDate.parse(rule.str("time_frame.since")).atStartOfDay() }.getOrNull()
        "all_time" -> null
        else -> now.minusDays(v)
    }
}

private fun endOf(unit: String, value: Int, last: LocalDate): LocalDate = when (unit) {
    "calendar_months" -> last.plusMonths(value.toLong()).withDayOfMonth(1)
    "calendar_years" -> LocalDate.of(last.year + value, 1, 1)
    else -> last.plusDays(value.toLong())
}

private fun compare(left: Int, op: String, right: Int, metric: String): Boolean {
    val r = isTimeMetric(metric, right)
    return when (op) { ">=" -> left >= r; ">" -> left > r; "=" -> left == r; "<" -> left < r; "<=" -> left <= r; else -> false }
}

private fun regsFor(filters: String, aircrafts: List<JsonObject>): Set<String> {
    val cats = filters.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    if (cats.isEmpty()) return emptySet()
    return aircrafts.filter { a -> a.str("category").split(',').map { it.trim().lowercase() }.any { it in cats } }
        .map { it.str("reg") }.toSet()
}

fun subMetrics(rule: JsonObject): List<JsonObject> {
    val raw = rule["sub_metrics"]
    if (raw is JsonArray) return raw.filterIsInstance<JsonObject>()
    return runCatching { (Api.json.parseToJsonElement(rule.str("sub_metrics")) as JsonArray).filterIsInstance<JsonObject>() }.getOrDefault(emptyList())
}

fun metricValue(f: JsonObject, metric: String): Int =
    if (metric == "landings.all") f.int("landings.day") + f.int("landings.night") else f.int(metric)

private fun typesOf(aircraftTypes: String): Set<String> =
    aircraftTypes.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

/** Upstream's filterFlightsByRule: the category filter and the aircraft type filter must both match. */
private fun filtered(flights: List<JsonObject>, rule: JsonObject, aircrafts: List<JsonObject>): List<JsonObject> {
    val regs = regsFor(rule.str("filters"), aircrafts)
    val types = typesOf(rule.str("aircraft_types"))
    return flights.filter {
        (regs.isEmpty() || it.str("aircraft.reg_name") in regs) &&
            (types.isEmpty() || it.str("aircraft.model").trim().lowercase() in types)
    }
}

fun evaluateCurrency(flights: List<JsonObject>, rule: JsonObject, aircrafts: List<JsonObject>, now: LocalDateTime = LocalDateTime.now()): CurrencyResult? {
    if (flights.isEmpty()) return null
    val since = startOf(rule, now)
    val qualifying = filtered(flights, rule, aircrafts).filter { f ->
        val d = date(f) ?: return@filter false
        since == null || !d.atStartOfDay().isBefore(since)
    }
    val metric = rule.str("metric")
    val total = qualifying.sumOf { metricValue(it, metric) }
    val mainMeets = compare(total, rule.str("comparison"), rule.int("target_value"), metric)
    val subs = subMetrics(rule).map { s ->
        val m = s.str("metric")
        val subTotal = qualifying.filter { metricValue(it, metric) > 0 }.sumOf { metricValue(it, m) }
        val target = isTimeMetric(m, s.int("target_value"))
        SubResult(m, s.str("comparison"), subTotal, target, compare(subTotal, s.str("comparison"), s.int("target_value"), m),
            if (target == 0 && subTotal > 0) 100.0 else subTotal * 100.0 / (if (target == 0) 1 else target))
    }
    return CurrencyResult(total, mainMeets && subs.all { it.meets }, mainMeets, subs)
}

private fun singleExpiry(flights: List<JsonObject>, metric: String, comparison: String, targetValue: Int, unit: String, value: Int, today: LocalDate): LocalDate? {
    if (flights.isEmpty() || metric.isEmpty() || unit == "since" || unit == "all_time") return null
    if (metric.startsWith("landings")) {
        val count: (JsonObject) -> Int = when (metric) {
            "landings.day" -> { f -> f.int("landings.day") }
            "landings.night" -> { f -> f.int("landings.night") }
            else -> { f -> f.int("landings.day") + f.int("landings.night") }
        }
        val events = flights.flatMap { f -> val d = date(f) ?: return@flatMap emptyList(); List(maxOf(0, count(f))) { d } }
            .sortedDescending()
        if (events.size < targetValue) return null
        return endOf(unit, value, events[if (targetValue != 0) targetValue - 1 else 0])
    }
    if (unit != "days" || value <= 0) return null
    if (comparison !in setOf(">=", ">")) return null
    val target = targetValue * 60
    val start = today.minusDays(value.toLong()).plusDays(1)
    fun ok(sum: Int) = if (comparison == ">=") sum >= target else sum > target
    val all = flights.mapNotNull { f -> date(f)?.let { it to metricValue(f, metric) } }.filter { it.second > 0 }.sortedBy { it.first }
    val window = all.filter { !it.first.isBefore(start) && !it.first.isAfter(today) }
    if (!ok(window.sumOf { it.second })) {
        // Not current: the last date the rule was still met.
        var left = 0; var sum = 0; var last: LocalDate? = null
        for (right in all.indices) {
            val rd = all[right].first
            sum += all[right].second
            while (left <= right && all[left].first.isBefore(rd.minusDays(value - 1L))) { sum -= all[left].second; left++ }
            if (ok(sum)) last = rd.plusDays(value.toLong())
        }
        return last
    }
    var running = 0
    for (i in window.indices.reversed()) {
        running += window[i].second
        if (ok(running)) return window[i].first.plusDays(value.toLong())
    }
    return null
}

fun currencyExpiry(flights: List<JsonObject>, rule: JsonObject, aircrafts: List<JsonObject>, today: LocalDate = LocalDate.now()): LocalDate? {
    val metric = rule.str("metric")
    if (flights.isEmpty() || metric.isEmpty()) return null
    val f = filtered(flights, rule, aircrafts)
    val unit = rule.str("time_frame.unit")
    val value = rule.int("time_frame.value")
    val main = singleExpiry(f, metric, rule.str("comparison").ifEmpty { ">=" }, rule.int("target_value"), unit, value, today)
    val subs = subMetrics(rule)
    if (subs.isEmpty()) return main
    val tied = f.filter { metricValue(it, metric) > 0 }
    return (listOf(main) + subs.map { s -> singleExpiry(tied, s.str("metric"), s.str("comparison").ifEmpty { ">=" }, s.int("target_value"), unit, value, today) })
        .filterNotNull().minOrNull()
}

/** "success", "warning" or "error", as upstream's getStatusBarColor. */
fun statusColor(meets: Boolean, percent: Double, comparison: String): String = when (comparison) {
    ">=", ">" -> if (meets) "success" else if (percent >= 75) "warning" else "error"
    "<=", "<" -> if (percent >= 75) "warning" else "success"
    else -> if (meets) "success" else "error"
}
