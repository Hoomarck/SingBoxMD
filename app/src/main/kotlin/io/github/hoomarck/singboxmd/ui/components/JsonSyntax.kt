package io.github.hoomarck.singboxmd.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle

enum class JsonTokenKind { PLAIN, KEY, STRING, NUMBER, LITERAL, COMMENT }

data class JsonToken(val kind: JsonTokenKind, val text: String)

/**
 * Small deterministic tokenizer for the read-only Mixin viewer. It intentionally
 * does not validate JSON; syntax errors are shown verbatim and comments are
 * highlighted without altering the persisted source.
 */
fun tokenizeJsonc(source: String): List<JsonToken> {
    val tokens = ArrayList<JsonToken>()
    val plain = StringBuilder()
    fun flushPlain() {
        if (plain.isNotEmpty()) {
            tokens.add(JsonToken(JsonTokenKind.PLAIN, plain.toString()))
            plain.clear()
        }
    }
    fun emit(kind: JsonTokenKind, text: String) {
        flushPlain()
        tokens.add(JsonToken(kind, text))
    }

    var index = 0
    while (index < source.length) {
        val ch = source[index]
        val next = source.getOrNull(index + 1)
        when {
            ch == '/' && next == '/' -> {
                val end = source.indexOf('\n', index).let { if (it < 0) source.length else it }
                emit(JsonTokenKind.COMMENT, source.substring(index, end))
                index = end
            }

            ch == '/' && next == '*' -> {
                val close = source.indexOf("*/", index + 2)
                val end = if (close < 0) source.length else close + 2
                emit(JsonTokenKind.COMMENT, source.substring(index, end))
                index = end
            }

            ch == '"' -> {
                var end = index + 1
                var escaped = false
                while (end < source.length) {
                    val current = source[end]
                    if (escaped) {
                        escaped = false
                    } else if (current == '\\') {
                        escaped = true
                    } else if (current == '"') {
                        end++
                        break
                    }
                    end++
                }
                val literal = source.substring(index, end.coerceAtMost(source.length))
                var lookahead = end.coerceAtMost(source.length)
                while (lookahead < source.length && source[lookahead].isWhitespace()) lookahead++
                val kind = if (lookahead < source.length && source[lookahead] == ':') {
                    JsonTokenKind.KEY
                } else {
                    JsonTokenKind.STRING
                }
                emit(kind, literal)
                index = end.coerceAtMost(source.length)
            }

            ch == '-' || ch.isDigit() -> {
                var end = index + 1
                while (end < source.length && (source[end].isDigit() || source[end] in ".eE+-")) end++
                emit(JsonTokenKind.NUMBER, source.substring(index, end))
                index = end
            }

            ch.isLetter() -> {
                var end = index + 1
                while (end < source.length && source[end].isLetter()) end++
                val word = source.substring(index, end)
                val kind = if (word in setOf("true", "false", "null")) JsonTokenKind.LITERAL else JsonTokenKind.PLAIN
                emit(kind, word)
                index = end
            }

            else -> {
                plain.append(ch)
                index++
            }
        }
    }
    flushPlain()
    return tokens
}

@Composable
fun JsonSyntaxText(
    source: String,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val annotated: AnnotatedString = remember(source, scheme) { highlightJsonc(source, scheme) }
    SelectionContainer(modifier = modifier) {
        Text(
            text = annotated,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = scheme.onSurface,
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState()),
        )
    }
}

/**
 * Live JSONC highlight for editable fields. It reuses [tokenizeJsonc] and the
 * same MD3E semantic color roles as [JsonSyntaxText]; text length is unchanged
 * so cursor and selection offsets stay identity-mapped.
 */
class JsoncVisualTransformation(private val colorScheme: ColorScheme) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText =
        TransformedText(highlightJsonc(text.text, colorScheme), OffsetMapping.Identity)
}

private fun highlightJsonc(source: String, scheme: ColorScheme): AnnotatedString {
    val tokens = tokenizeJsonc(source)
    return buildAnnotatedString {
        tokens.forEach { token ->
            val style = when (token.kind) {
                JsonTokenKind.KEY -> SpanStyle(color = scheme.primary, fontWeight = FontWeight.SemiBold)
                JsonTokenKind.STRING -> SpanStyle(color = scheme.tertiary)
                JsonTokenKind.NUMBER -> SpanStyle(color = scheme.secondary, fontWeight = FontWeight.Medium)
                JsonTokenKind.LITERAL -> SpanStyle(color = scheme.error, fontWeight = FontWeight.Medium)
                JsonTokenKind.COMMENT -> SpanStyle(color = scheme.onSurfaceVariant)
                JsonTokenKind.PLAIN -> SpanStyle(color = scheme.onSurface)
            }
            withStyle(style) { append(token.text) }
        }
    }
}
