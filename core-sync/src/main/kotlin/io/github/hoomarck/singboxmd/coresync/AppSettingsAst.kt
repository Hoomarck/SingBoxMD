package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.AppSettings
import io.github.hoomarck.singboxmd.coreconfig.SharedHash
import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import io.github.hoomarck.singboxmd.coreconfig.parseJsonObject
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import java.nio.file.Path

/**
 * AST-only Windows app_settings.json interop. Unknown Windows-exclusive fields
 * (including nested objects and arrays) are carried over untouched.
 */
object AppSettingsAst {
    /** Returns a new object containing only actually-present shared keys. No defaults are added. */
    @JvmStatic
    fun readSharedSettings(settings: JsonObject): JsonObject {
        val entries = LinkedHashMap<String, JsonElement>()
        for (key in SharedHash.SHARED_SETTING_KEYS) {
            if (settings.containsKey(key)) entries[key] = settings.getValue(key)
        }
        return JsonObject(entries)
    }

    /**
     * Copies [existing] without interpreting its fields, then replaces only the
     * recognized shared keys supplied by [patch]. Unrecognized patch keys are ignored.
     */
    @JvmStatic
    fun patchSharedSettings(existing: JsonObject?, patch: JsonObject): JsonObject {
        val entries = LinkedHashMap<String, JsonElement>()
        existing?.entries?.forEach { (key, value) -> entries[key] = value }
        for (key in SharedHash.SHARED_SETTING_KEYS) {
            if (patch.containsKey(key)) entries[key] = patch.getValue(key)
        }
        return JsonObject(entries)
    }

    /** Converts a typed shared model into a patch containing its 14 shared keys. */
    @JvmStatic
    fun sharedPatch(settings: AppSettings): JsonObject {
        val encoded = SharedJson.parseToJsonElement(SharedJson.encodeToString(AppSettings.serializer(), settings)) as JsonObject
        return readSharedSettings(encoded)
    }
}

/**
 * File-backed AST store. Reading falls back to {} on a corrupt file just like
 * Windows AppSettingsService.Load; patching refuses to overwrite a corrupt AST
 * so unknown Windows fields cannot be silently destroyed.
 */
class AppSettingsAstStore(private val filesDir: Path) {
    val file: Path = filesDir.resolve(FILE_NAME)

    fun load(): JsonObject? {
        if (!Files.isRegularFile(file)) return null
        return parseJsonObject(FileSupport.readText(file), "app_settings.json")
    }

    fun readSharedSettings(): JsonObject {
        val root = try {
            load()
        } catch (_: Exception) {
            null
        }
        return root?.let { AppSettingsAst.readSharedSettings(it) } ?: JsonObject(emptyMap())
    }

    fun write(settings: JsonObject) {
        FileSupport.writeTextAtomically(file, FileSupport.pretty(settings))
    }

    fun patchSharedSettings(patch: JsonObject): JsonObject {
        val existing = load() ?: JsonObject(emptyMap())
        val merged = AppSettingsAst.patchSharedSettings(existing, patch)
        write(merged)
        return merged
    }

    fun patchActiveProfileId(id: String) {
        patchSharedSettings(JsonObject(mapOf("ActiveProfileId" to JsonPrimitive(id))))
    }

    companion object {
        const val FILE_NAME: String = "app_settings.json"
    }
}
