package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.coreconfig.ConfigSyntaxException
import io.github.hoomarck.singboxmd.coreconfig.MixinMerger
import io.github.hoomarck.singboxmd.coreconfig.PrettyJson
import io.github.hoomarck.singboxmd.ui.components.JsonTokenKind
import io.github.hoomarck.singboxmd.ui.components.tokenizeJsonc
import kotlinx.serialization.json.JsonObject

enum class MixinValidationStatus {
    /** Blank, whitespace-only or comment-only content: valid and merges no fields. */
    BLANK,

    /** A JSONC object root passed MixinMerger.parse and the size limit. */
    VALID,

    /** Syntax error, non-object root or oversized content; must never be written to disk. */
    INVALID,
}

data class MixinValidationResult(
    val status: MixinValidationStatus,
    val topLevelKeys: Int = 0,
    val hasComments: Boolean = false,
    val errorMessage: String? = null,
) {
    val isValid: Boolean get() = status != MixinValidationStatus.INVALID
}

/**
 * Pure Kotlin validation and formatting helpers for the mobile Mixin editor.
 * Validation is delegated to the same :core-config MixinMerger.parse used by
 * the runtime so the editor accepts exactly what the core accepts (JSONC
 * comments, trailing commas, object root, 2 MB upper bound).
 */
object MixinEditorValidator {
    const val MAX_MIXIN_BYTES: Int = 2 * 1024 * 1024

    fun validate(
        text: String,
        fileName: String,
        maxBytes: Int = MAX_MIXIN_BYTES,
    ): MixinValidationResult {
        val byteSize = text.toByteArray(Charsets.UTF_8).size
        if (byteSize > maxBytes) {
            return MixinValidationResult(
                status = MixinValidationStatus.INVALID,
                hasComments = hasComments(text),
                errorMessage = "Mixin 内容超过大小上限：$byteSize 字节（上限 ${formatLimit(maxBytes)}）",
            )
        }
        val tokens = tokenizeJsonc(text)
        val hasComments = tokens.any { it.kind == JsonTokenKind.COMMENT }
        if (text.isBlank() || tokens.all { it.kind == JsonTokenKind.COMMENT || it.text.isBlank() }) {
            return MixinValidationResult(
                status = MixinValidationStatus.BLANK,
                hasComments = hasComments,
            )
        }
        return try {
            val parsed = MixinMerger.parse(text, fileName)
            MixinValidationResult(
                status = MixinValidationStatus.VALID,
                topLevelKeys = parsed.size,
                hasComments = hasComments,
            )
        } catch (error: ConfigSyntaxException) {
            MixinValidationResult(
                status = MixinValidationStatus.INVALID,
                hasComments = hasComments,
                errorMessage = error.message?.takeIf { it.isNotBlank() } ?: "JSONC 语法错误（$fileName）",
            )
        }
    }

    /**
     * Uses the same tokenizer as the syntax highlighter, so line or block
     * comment markers inside JSON strings (for example "https://example.com")
     * are not treated as comments.
     */
    fun hasComments(text: String): Boolean =
        tokenizeJsonc(text).any { it.kind == JsonTokenKind.COMMENT }

    /**
     * Pretty-prints a valid JSONC object with two-space indentation. Comments
     * and trailing commas are intentionally dropped by the parse; callers must
     * ask for confirmation first when [hasComments] is true.
     */
    fun format(text: String, fileName: String = "mixin"): String {
        val parsed = MixinMerger.parse(text, fileName)
        return PrettyJson.encodeToString(JsonObject.serializer(), parsed)
    }

    private fun formatLimit(bytes: Int): String = when {
        bytes % (1024 * 1024) == 0 -> "${bytes / (1024 * 1024)} MB"
        bytes % 1024 == 0 -> "${bytes / 1024} KB"
        else -> "$bytes 字节"
    }
}
