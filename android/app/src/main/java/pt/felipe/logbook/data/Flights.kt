package pt.felipe.logbook.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import pt.felipe.logbook.engine.Api
import pt.felipe.logbook.engine.int
import pt.felipe.logbook.engine.jsonOf
import pt.felipe.logbook.engine.str
import pt.felipe.logbook.engine.with

val TIME_KEYS = listOf("se_time", "me_time", "mcc_time", "total_time", "night_time", "ifr_time",
    "pic_time", "co_pilot_time", "dual_time", "instructor_time", "cc_time")

/**
 * Fork: the cross-country time a new flight gets, as models.CrossCountryOf in the engine: the whole
 * flight when it lands away from its departure or is tagged "XC" (a round trip with a landing
 * elsewhere). Nothing until both places are entered.
 */
fun crossCountryOf(dep: String, arr: String, tags: String, total: Int): Int = when {
    dep.isBlank() || arr.isBlank() || total <= 0 -> 0
    dep != arr || tags.split(",").any { it.trim().equals("XC", ignoreCase = true) } -> total
    else -> 0
}

/** A new flight, as upstream's FLIGHT_INITIAL_STATE. */
fun newFlight(): JsonObject = jsonOf(
    "uuid" to "new",
    "date" to today(),
    "departure" to mapOf("place" to "", "time" to ""),
    "arrival" to mapOf("place" to "", "time" to ""),
    "aircraft" to mapOf("model" to "", "reg_name" to ""),
    "time" to TIME_KEYS.associateWith { 0 },
    "landings" to mapOf("day" to 0, "night" to 0),
    "sim" to mapOf("type" to "", "time" to 0),
    "pic_name" to "",
    "remarks" to "",
    "tags" to "",
    "custom_fields" to "{}",
)

/** custom_fields travels as a JSON string; this is its object. */
fun customFieldsOf(f: JsonObject): JsonObject {
    val raw = f["custom_fields"]
    if (raw is JsonObject) return raw
    val s = (raw as? JsonPrimitive)?.content.orEmpty()
    return runCatching { Api.json.parseToJsonElement(s) as JsonObject }.getOrDefault(JsonObject(emptyMap()))
}

fun JsonObject.withCustomField(uuid: String, value: String): JsonObject =
    with("custom_fields", JsonPrimitive(JsonObject(customFieldsOf(this) + (uuid to JsonPrimitive(value))).toString()))

/** What the web UI sends: custom fields only for fields that still exist, landings as numbers. */
fun forApi(f: JsonObject, fieldUUIDs: Set<String>): JsonObject {
    val cf = JsonObject(customFieldsOf(f).filterKeys { it in fieldUUIDs })
    return JsonObject(f - "redraw" - "copy_persons")
        .with("custom_fields", JsonPrimitive(cf.toString()))
        .with("landings.day", f.int("landings.day"))
        .with("landings.night", f.int("landings.night"))
}

/** "LPOV-LPVL" or the simulator type, for titles. */
fun route(f: JsonObject): String {
    val d = f.str("departure.place")
    val a = f.str("arrival.place")
    return if (d.isNotEmpty() || a.isNotEmpty()) "$d-$a" else f.str("sim.type").ifEmpty { "Simulator" }
}
