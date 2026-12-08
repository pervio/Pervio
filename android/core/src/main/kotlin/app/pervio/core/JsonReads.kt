package app.pervio.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

// Reading a field only when it is the kind expected. What the agents and the
// scripts print is read one field at a time: a field of the wrong kind is as
// good as missing, and never takes the rest of the line down with it.

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

internal fun JsonObject.long(key: String): Long? {
    val p = (this[key] as? JsonPrimitive)?.takeIf { !it.isString } ?: return null
    return p.longOrNull ?: p.doubleOrNull?.takeIf { it == Math.floor(it) && !it.isInfinite() }?.toLong()
}

internal fun JsonObject.int(key: String): Int? =
    long(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

internal fun JsonObject.double(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

/** A list of objects, and only when every entry is one. */
internal fun JsonObject.objects(key: String): List<JsonObject>? = asObjects(this[key])

internal fun asObjects(e: JsonElement?): List<JsonObject>? {
    val arr = e as? JsonArray ?: return null
    return if (arr.all { it is JsonObject }) arr.map { it as JsonObject } else null
}

/** A list of strings, and only when every entry is one. */
internal fun JsonObject.strings(key: String): List<String>? {
    val arr = this[key] as? JsonArray ?: return null
    return if (arr.all { it is JsonPrimitive && it.isString }) arr.map { (it as JsonPrimitive).content } else null
}

/** The text as a JSON value, or null when it is not JSON at all. */
internal fun parseJsonOrNull(text: String): JsonElement? = try {
    Json.parseToJsonElement(text)
} catch (_: Exception) {
    null
}
