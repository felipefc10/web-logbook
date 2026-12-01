package pt.felipe.logbook.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

// Screens edit the engine's JSON as it is, so fields this app does not know
// (a newer upstream version) go back to the engine untouched.

/** The value at a dotted path; an empty path is the value itself (an array item, say). */
fun JsonElement?.at(path: String): JsonElement? {
    if (path.isEmpty()) return this
    var cur: JsonElement? = this
    for (k in path.split('.')) cur = (cur as? JsonObject)?.get(k) ?: return null
    return cur
}

fun JsonElement?.str(path: String): String = (at(path) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: ""
fun JsonElement?.int(path: String): Int = (at(path) as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() ?: it.content.toIntOrNull() } ?: 0
fun JsonElement?.long(path: String): Long = (at(path) as? JsonPrimitive)?.longOrNull ?: 0L
fun JsonElement?.double(path: String): Double = (at(path) as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() } ?: 0.0
fun JsonElement?.bool(path: String): Boolean = (at(path) as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.intOrNull == 1) } ?: false
fun JsonElement?.obj(path: String): JsonObject = at(path) as? JsonObject ?: JsonObject(emptyMap())
fun JsonElement?.arr(path: String = ""): List<JsonElement> =
    ((if (path.isEmpty()) this else at(path)) as? JsonArray)?.toList() ?: emptyList()
val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray)?.toList() ?: emptyList()

/** Returns a copy with the value at a dotted path replaced, creating objects on the way. */
fun JsonObject.with(path: String, value: JsonElement): JsonObject {
    val keys = path.split('.')
    fun set(o: JsonObject, i: Int): JsonObject {
        val k = keys[i]
        val m = o.toMutableMap()
        m[k] = if (i == keys.lastIndex) value else set(o[k] as? JsonObject ?: JsonObject(emptyMap()), i + 1)
        return JsonObject(m)
    }
    return set(this, 0)
}

fun JsonObject.with(path: String, value: String) = with(path, JsonPrimitive(value))
fun JsonObject.with(path: String, value: Number) = with(path, JsonPrimitive(value))
fun JsonObject.with(path: String, value: Boolean) = with(path, JsonPrimitive(value))

fun jsonOf(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to toJson(v) })

fun toJson(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to toJson(x) })
    is List<*> -> JsonArray(v.map { toJson(it) })
    else -> JsonPrimitive(v.toString())
}
