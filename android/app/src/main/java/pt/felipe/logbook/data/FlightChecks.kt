package pt.felipe.logbook.data

import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.engine.int
import pt.felipe.logbook.engine.str

/**
 * Times of a flight that should add up but don't. The web logbook has the same rules in
 * util/flightChecks.js; keep both in step (their tests share the same cases).
 *
 * - single pilot (SE + ME) equals the total, or multi-pilot time equals it when there is some
 * - PIC + co-pilot + dual + instructor equals the total; PIC + co-pilot + dual is accepted too when
 *   instructor time is logged, since instructor time is also PIC time
 * - night and IFR are not more than the total
 * - the total matches the block time from the departure and arrival times, when both are set
 * A flight with no total time (an FSTD session) is only checked for night and IFR.
 */
data class FlightIssue(val code: String, val message: String)

fun checkFlight(f: JsonObject, fmt: (Int) -> String = { "$it min" }): List<FlightIssue> {
    fun v(k: String) = f.int("time.$k")
    val total = v("total_time")
    val issues = mutableListOf<FlightIssue>()
    fun add(code: String, message: String) { issues += FlightIssue(code, message) }

    if (v("night_time") > total) add("night", "Night ${fmt(v("night_time"))} is more than the total ${fmt(total)}")
    if (v("ifr_time") > total) add("ifr", "IFR ${fmt(v("ifr_time"))} is more than the total ${fmt(total)}")
    if (total == 0) return issues

    if (v("mcc_time") > 0) {
        if (v("mcc_time") != total) add("pilots", "Multi-pilot ${fmt(v("mcc_time"))} is not the total ${fmt(total)}")
    } else {
        val sp = v("se_time") + v("me_time")
        if (sp != total) add("pilots", "SE + ME ${fmt(sp)} is not the total ${fmt(total)}")
    }

    val fn = v("pic_time") + v("co_pilot_time") + v("dual_time")
    val instr = v("instructor_time")
    if (fn + instr != total && !(instr > 0 && fn == total)) {
        add("function", "PIC + Co-pilot + Dual + Instructor ${fmt(fn + instr)} is not the total ${fmt(total)}")
    }

    val block = blockMinutes(f.str("departure.time"), f.str("arrival.time"))
    if (block != null && block != total) {
        add("block", "Total ${fmt(total)} is not the block time ${fmt(block)} from the departure and arrival times")
    }
    return issues
}

/** The flights with issues, in the order given. */
fun checkLogbook(flights: List<JsonObject>, fmt: (Int) -> String): List<Pair<JsonObject, List<FlightIssue>>> =
    flights.map { it to checkFlight(it, fmt) }.filter { it.second.isNotEmpty() }
