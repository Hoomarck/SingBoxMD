package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/** Raised when a profile, Mixin or generated value is not valid relaxed JSON. */
class ConfigSyntaxException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

@OptIn(ExperimentalSerializationApi::class)
internal val RelaxedJson: Json = Json {
    allowTrailingComma = true
    isLenient = false
}

@OptIn(ExperimentalSerializationApi::class)
internal val PrettyJson: Json = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

/**
 * Mutable, insertion-ordered JSON tree used inside the pure config pipeline.
 *
 * kotlinx.serialization's JsonObject is immutable. Rebuilding it at every nested
 * mutation would obscure the Windows algorithm, so the builder works on this small
 * tree and converts back to JsonObject only at its public boundary.
 */
internal sealed interface JValue {
    fun deepCopy(): JValue
}

internal data class JObject(val entries: LinkedHashMap<String, JValue> = LinkedHashMap()) : JValue {
    operator fun get(key: String): JValue? = entries[key]
    operator fun set(key: String, value: JValue) {
        entries[key] = value
    }

    fun remove(key: String): JValue? = entries.remove(key)
    fun containsKey(key: String): Boolean = entries.containsKey(key)

    override fun deepCopy(): JValue = JObject(
        LinkedHashMap<String, JValue>().also { copy ->
            entries.forEach { (key, value) -> copy[key] = value.deepCopy() }
        },
    )
}

internal data class JArray(val items: MutableList<JValue> = mutableListOf()) : JValue {
    override fun deepCopy(): JValue = JArray(items.mapTo(mutableListOf()) { it.deepCopy() })
}

internal data class JString(val value: String) : JValue {
    override fun deepCopy(): JValue = this
}

internal data class JNumber(val raw: String) : JValue {
    override fun deepCopy(): JValue = this
}

internal data class JBool(val value: Boolean) : JValue {
    override fun deepCopy(): JValue = this
}

internal object JNull : JValue {
    override fun deepCopy(): JValue = this
}

internal fun JsonElement.toJValue(): JValue = when (this) {
    is JsonObject -> JObject(
        LinkedHashMap<String, JValue>().also { target ->
            entries.forEach { (key, value) -> target[key] = value.toJValue() }
        },
    )

    is JsonArray -> JArray(mapTo(mutableListOf()) { it.toJValue() })
    is JsonNull -> JNull
    is JsonPrimitive -> when {
        isString -> JString(content)
        content == "true" -> JBool(true)
        content == "false" -> JBool(false)
        else -> JNumber(content)
    }
}

internal fun JValue.toJsonElement(): JsonElement = when (this) {
    is JObject -> JsonObject(
        LinkedHashMap<String, JsonElement>().also { target ->
            entries.forEach { (key, value) -> target[key] = value.toJsonElement() }
        },
    )

    is JArray -> JsonArray(items.map { it.toJsonElement() })
    is JString -> JsonPrimitive(value)
    is JNumber -> Json.parseToJsonElement(raw) as JsonPrimitive
    is JBool -> JsonPrimitive(value)
    JNull -> JsonNull
}

internal fun JValue.toPrettyJson(): String = PrettyJson.encodeToString(JsonElement.serializer(), toJsonElement())

internal fun JObject.objectAt(key: String): JObject? = entries[key] as? JObject

internal fun JObject.arrayAt(key: String): JArray? = entries[key] as? JArray

internal fun JObject.stringAt(key: String): String? = (entries[key] as? JString)?.value

internal fun JObject.boolAt(key: String): Boolean? = (entries[key] as? JBool)?.value

internal fun JObject.intAt(key: String): Int? = (entries[key] as? JNumber)?.raw?.toIntOrNull()

internal fun JObject.getOrCreateObject(key: String): JObject {
    val existing = entries[key] as? JObject
    if (existing != null) return existing
    return JObject().also { entries[key] = it }
}

internal fun JObject.getOrCreateArray(key: String): JArray {
    val existing = entries[key] as? JArray
    if (existing != null) return existing
    return JArray().also { entries[key] = it }
}

internal fun JValue?.isAbsentOrNull(): Boolean = this == null || this is JNull

internal fun JValue.asObjectOrNull(): JObject? = this as? JObject

internal fun JValue.asArrayOrNull(): JArray? = this as? JArray

/**
 * Removes JavaScript-style comments outside strings, as System.Text.Json's
 * JsonCommentHandling.Skip does. Both // and /* ... */ are accepted; the
 * contents of JSON strings (including URLs) are never touched.
 */
internal fun stripJsonComments(text: String): String {
    val output = StringBuilder(text.length)
    var index = 0
    var inString = false
    var escaped = false
    while (index < text.length) {
        val current = text[index]
        if (inString) {
            output.append(current)
            if (escaped) {
                escaped = false
            } else if (current == '\\') {
                escaped = true
            } else if (current == '"') {
                inString = false
            }
            index++
            continue
        }
        if (current == '"') {
            inString = true
            output.append(current)
            index++
            continue
        }
        if (current == '/' && index + 1 < text.length && text[index + 1] == '/') {
            index += 2
            while (index < text.length && text[index] != '\n' && text[index] != '\r') {
                index++
            }
            continue
        }
        if (current == '/' && index + 1 < text.length && text[index + 1] == '*') {
            val end = text.indexOf("*/", startIndex = index + 2)
            if (end < 0) throw ConfigSyntaxException("JSON 块注释未闭合")
            output.append(' ')
            index = end + 2
            continue
        }
        output.append(current)
        index++
    }
    return output.toString()
}

internal fun parseJsonObject(text: String, source: String = "config", allowEmpty: Boolean = false): JsonObject {
    val withoutBom = text.removePrefix("\uFEFF")
    val cleaned = stripJsonComments(withoutBom).trim()
    if (cleaned.isEmpty()) {
        if (allowEmpty) return JsonObject(emptyMap())
        throw ConfigSyntaxException("JSON 为空：$source")
    }
    val element = try {
        RelaxedJson.parseToJsonElement(cleaned)
    } catch (error: SerializationException) {
        throw ConfigSyntaxException("JSON 语法错误（$source）：${error.message}", error)
    } catch (error: IllegalArgumentException) {
        throw ConfigSyntaxException("JSON 语法错误（$source）：${error.message}", error)
    }
    return element as? JsonObject
        ?: throw ConfigSyntaxException("根节点必须是 JSON 对象（{ ... }）：$source")
}

/**
 * JSON string writer matching System.Text.Json's
 * JavaScriptEncoder.UnsafeRelaxedJsonEscaping for the values that can appear
 * in shared settings. BMP letters (Chinese, Hangul, accented Latin, ...) stay
 * raw UTF-8; JSON-mandatory escapes, controls, separators, private-use and
 * unassigned code units, and UTF-16 surrogates use \\uXXXX with uppercase hex.
 */
internal fun appendRelaxedJsonString(output: StringBuilder, value: String) {
    output.append('"')
    for (char in value) {
        when (char) {
            '"' -> output.append("\\\"")
            '\\' -> output.append("\\\\")
            '\b' -> output.append("\\b")
            '\u000C' -> output.append("\\f")
            '\n' -> output.append("\\n")
            '\r' -> output.append("\\r")
            '\t' -> output.append("\\t")
            else -> {
                if (needsUnicodeEscape(char)) appendUnicodeEscape(output, char.code)
                else output.append(char)
            }
        }
    }
    output.append('"')
}

private fun needsUnicodeEscape(char: Char): Boolean {
    val code = char.code
    if (code < 0x20 || code in 0x7F..0x9F) return true
    if (code <= 0x7E) return false // printable ASCII other than quote / backslash
    if (code == 0xFEFF) return true
    return when (Character.getType(code)) {
        Character.UNASSIGNED.toInt(),
        Character.PRIVATE_USE.toInt(),
        Character.SURROGATE.toInt(),
        Character.SPACE_SEPARATOR.toInt(),
        Character.LINE_SEPARATOR.toInt(),
        Character.PARAGRAPH_SEPARATOR.toInt(),
        -> true

        else -> false
    }
}

private fun appendUnicodeEscape(output: StringBuilder, code: Int) {
    output.append("\\u")
    output.append(String.format(Locale.ROOT, "%04X", code))
}
