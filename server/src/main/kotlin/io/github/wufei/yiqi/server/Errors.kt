package io.github.wufei.yiqi.server

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.TreeMap

class ApiException(
    val status: Int,
    val code: String,
    override val message: String,
) : RuntimeException(message)

fun badRequest(message: String): Nothing = throw ApiException(400, "bad_request", message)
fun unauthorized(message: String): Nothing = throw ApiException(401, "unauthorized", message)
fun notFound(message: String): Nothing = throw ApiException(404, "not_found", message)
fun methodNotAllowed(message: String): Nothing = throw ApiException(405, "method_not_allowed", message)
fun conflict(code: String, message: String): Nothing = throw ApiException(409, code, message)
fun payloadTooLarge(message: String): Nothing = throw ApiException(413, "payload_too_large", message)
fun serviceUnavailable(message: String): Nothing = throw ApiException(503, "service_unavailable", message)

object JsonHelpers {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun errorJson(code: String, message: String, extraOk: Boolean? = null): String {
        return buildJsonObject {
            if (extraOk != null) put("ok", extraOk)
            put("error", code)
            put("message", message)
        }.toString()
    }

    fun parseObject(raw: String): JsonObject {
        if (raw.isBlank()) badRequest("Request body must not be empty")
        val element = try {
            json.parseToJsonElement(raw)
        } catch (e: Exception) {
            badRequest("Invalid JSON body: ${e.message}")
        }
        return element as? JsonObject ?: badRequest("JSON body must be an object")
    }

    fun parseElement(raw: String): JsonElement = json.parseToJsonElement(raw)

    fun JsonObject.reqString(key: String): String {
        val el = this[key] ?: badRequest("Missing required string field '$key'")
        val prim = el as? JsonPrimitive ?: badRequest("Field '$key' must be a string")
        if (!prim.isString) badRequest("Field '$key' must be a string")
        return prim.content
    }

    fun JsonObject.optString(key: String, default: String): String {
        val el = this[key] ?: return default
        if (el is JsonNull) return default
        val prim = el as? JsonPrimitive ?: badRequest("Field '$key' must be a string")
        if (!prim.isString) badRequest("Field '$key' must be a string")
        return prim.content
    }

    fun JsonObject.nullableString(key: String): String? {
        val el = this[key] ?: return null
        if (el is JsonNull) return null
        val prim = el as? JsonPrimitive ?: badRequest("Field '$key' must be a string or null")
        if (!prim.isString) badRequest("Field '$key' must be a string or null")
        return prim.content
    }

    fun JsonObject.reqLong(key: String): Long {
        val el = this[key] ?: badRequest("Missing required integer field '$key'")
        val prim = el as? JsonPrimitive ?: badRequest("Field '$key' must be an integer")
        if (prim.isString || prim.booleanOrNull != null) badRequest("Field '$key' must be an integer")
        return prim.longOrNull ?: badRequest("Field '$key' must be an integer")
    }

    fun JsonObject.optLong(key: String, default: Long): Long {
        val el = this[key] ?: return default
        if (el is JsonNull) return default
        val prim = el as? JsonPrimitive ?: badRequest("Field '$key' must be an integer")
        if (prim.isString || prim.booleanOrNull != null) badRequest("Field '$key' must be an integer")
        return prim.longOrNull ?: badRequest("Field '$key' must be an integer")
    }

    fun JsonObject.nullableLong(key: String): Long? {
        val el = this[key] ?: return null
        if (el is JsonNull) return null
        val prim = el as? JsonPrimitive ?: badRequest("Field '$key' must be an integer or null")
        if (prim.isString || prim.booleanOrNull != null) badRequest("Field '$key' must be an integer or null")
        return prim.longOrNull ?: badRequest("Field '$key' must be an integer or null")
    }

    fun JsonObject.reqArray(key: String): JsonArray {
        val el = this[key] ?: badRequest("Missing required array field '$key'")
        return el as? JsonArray ?: badRequest("Field '$key' must be an array")
    }

    fun JsonObject.reqObject(key: String): JsonObject {
        val el = this[key] ?: badRequest("Missing required object field '$key'")
        return el as? JsonObject ?: badRequest("Field '$key' must be an object")
    }

    fun canonicalize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> {
            val sorted = TreeMap<String, JsonElement>()
            for ((k, v) in element) {
                sorted[k] = canonicalize(v)
            }
            JsonObject(sorted)
        }
        is JsonArray -> JsonArray(element.map(::canonicalize))
        else -> element
    }

    fun canonicalString(element: JsonElement): String = canonicalize(element).toString()
}
