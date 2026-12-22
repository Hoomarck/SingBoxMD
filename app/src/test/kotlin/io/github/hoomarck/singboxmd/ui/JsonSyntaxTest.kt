package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.ui.components.JsonTokenKind
import io.github.hoomarck.singboxmd.ui.components.tokenizeJsonc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonSyntaxTest {
    @Test
    fun tokenizer_preservesEveryCharacter_andClassifiesKeysStringsCommentsAndLiterals() {
        val source = """
            // pre-mixin
            {
              "outbounds": [ /* block */ { "tag": "HK-01", "mtu": 9000, "enabled": true } ]
            }
        """.trimIndent()
        val tokens = tokenizeJsonc(source)
        assertEquals(source, tokens.joinToString("") { it.text })

        val kinds = tokens.map { it.kind }
        assertTrue(JsonTokenKind.COMMENT in kinds)
        assertTrue(JsonTokenKind.KEY in kinds)
        assertTrue(JsonTokenKind.STRING in kinds)
        assertTrue(JsonTokenKind.NUMBER in kinds)
        assertTrue(JsonTokenKind.LITERAL in kinds)
        assertEquals("\"outbounds\"", tokens.first { it.kind == JsonTokenKind.KEY }.text)
        assertEquals("\"HK-01\"", tokens.filter { it.kind == JsonTokenKind.STRING }.first().text)
        assertEquals("9000", tokens.first { it.kind == JsonTokenKind.NUMBER }.text)
        assertEquals("true", tokens.first { it.kind == JsonTokenKind.LITERAL }.text)
    }

    @Test
    fun escapedQuotesAndUnclosedComment_doNotThrow() {
        val source = """{"key":"a\"b","tail":false} /* unterminated"""
        val tokens = tokenizeJsonc(source)
        assertEquals(source, tokens.joinToString("") { it.text })
        assertTrue(tokens.any { it.kind == JsonTokenKind.LITERAL && it.text == "false" })
        assertEquals("/* unterminated", tokens.last().text)
    }
}
