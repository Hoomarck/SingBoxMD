package io.github.hoomarck.singboxmd.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MixinEditorValidatorTest {
    @Test
    fun validJsoncWithLineBlockCommentsAndTrailingCommas_isAccepted() {
        val content = """
            {
              // 前置节点选择
              "outbounds": [
                { "type": "direct", "tag": "direct" },
              ],
              /* 路由配置 */
              "route": {
                "final": "direct",
              },
            }
        """.trimIndent()

        val result = MixinEditorValidator.validate(content, "mixin_pre.json")

        assertEquals(MixinValidationStatus.VALID, result.status)
        assertTrue(result.isValid)
        assertEquals(2, result.topLevelKeys)
        assertTrue(result.hasComments)
        assertEquals(null, result.errorMessage)
    }

    @Test
    fun blankWhitespaceAndCommentOnlyContent_isBlankButValid() {
        listOf("", "   \n\t", "// only a line comment\n/* only a block comment */").forEach { content ->
            val result = MixinEditorValidator.validate(content, "mixin_pre.json")
            assertEquals("content=[$content]", MixinValidationStatus.BLANK, result.status)
            assertTrue(result.isValid)
            assertEquals(0, result.topLevelKeys)
        }
        assertTrue(MixinEditorValidator.validate("// only a line comment", "mixin_pre.json").hasComments)
        assertFalse(MixinEditorValidator.validate("  ", "mixin_pre.json").hasComments)
    }

    @Test
    fun emptyObject_isValidWithZeroTopLevelKeys() {
        val result = MixinEditorValidator.validate("{}", "mixin_pre.json")

        assertEquals(MixinValidationStatus.VALID, result.status)
        assertEquals(0, result.topLevelKeys)
    }

    @Test
    fun invalidSyntax_isRejectedWithConfigSyntaxMessage() {
        listOf(
            """{"outbounds": [}""",
            """{"outbounds": [""",
            """{"tag": "missing-quote}""",
            """{"a": 1 /* unclosed block comment }""",
            """{not json}""",
        ).forEach { content ->
            val result = MixinEditorValidator.validate(content, "mixin_post.json")
            assertEquals("content=$content", MixinValidationStatus.INVALID, result.status)
            assertFalse(result.isValid)
            assertNotNull(result.errorMessage)
            assertTrue(result.errorMessage!!.isNotBlank())
        }
    }

    @Test
    fun nonObjectRootArrayOrScalar_isRejected() {
        listOf("[1, 2, 3]", "42", "\"text\"", "true", "null").forEach { content ->
            val result = MixinEditorValidator.validate(content, "mixin_post.json")
            assertEquals("content=$content", MixinValidationStatus.INVALID, result.status)
            assertFalse(result.isValid)
            assertTrue(
                "root type error should be explicit, got ${result.errorMessage}",
                result.errorMessage!!.contains("根节点必须是 JSON 对象"),
            )
        }
    }

    @Test
    fun oversizedContent_isRejectedByDefaultTwoMegabyteLimit() {
        val payload = "{\"a\":\"" + "x".repeat(MixinEditorValidator.MAX_MIXIN_BYTES) + "\"}"
        assertTrue(payload.toByteArray(Charsets.UTF_8).size > MixinEditorValidator.MAX_MIXIN_BYTES)

        val result = MixinEditorValidator.validate(payload, "mixin_pre.json")

        assertEquals(MixinValidationStatus.INVALID, result.status)
        assertFalse(result.isValid)
        assertTrue(result.errorMessage!!.contains("2 MB"))
    }

    @Test
    fun customByteLimit_countsUtf8BytesNotCharacters() {
        val text = "{\"a\":\"中文\"}"
        val bytes = text.toByteArray(Charsets.UTF_8).size
        assertEquals(MixinValidationStatus.VALID, MixinEditorValidator.validate(text, "mixin.json", maxBytes = bytes).status)
        assertEquals(MixinValidationStatus.INVALID, MixinEditorValidator.validate(text, "mixin.json", maxBytes = bytes - 1).status)
    }

    @Test
    fun commentDetection_ignoresSlashMarkersInsideStrings() {
        val stringOnly = """
            {
              "url": "https://example.com/a//b",
              "note": "/* not a comment */",
              "quoted": "escaped \" // still inside string"
            }
        """.trimIndent()

        assertFalse(MixinEditorValidator.hasComments(stringOnly))
        val result = MixinEditorValidator.validate(stringOnly, "mixin_pre.json")
        assertEquals(MixinValidationStatus.VALID, result.status)
        assertFalse(result.hasComments)

        assertTrue(MixinEditorValidator.hasComments("""{"url":"https://example.com"} // trailing"""))
        assertTrue(MixinEditorValidator.hasComments("""{"a": 1} /* trailing */"""))
        assertTrue(MixinEditorValidator.hasComments("// leading\n{\"a\": 1}"))
    }

    @Test
    fun format_prettyPrintsWithTwoSpaces_dropsCommentsAndTrailingCommas() {
        val content = """
            {
              // 节点
              "outbounds": [
                { "type": "direct", "tag": "direct" },
              ],
              /* 路由 */
              "route": {
                "final": "direct",
              },
            }
        """.trimIndent()

        val formatted = MixinEditorValidator.format(content, "mixin_pre.json")

        val expected = listOf(
            "{",
            "  \"outbounds\": [",
            "    {",
            "      \"type\": \"direct\",",
            "      \"tag\": \"direct\"",
            "    }",
            "  ],",
            "  \"route\": {",
            "    \"final\": \"direct\"",
            "  }",
            "}",
        ).joinToString("\n")
        assertEquals(expected, formatted)
        assertFalse(MixinEditorValidator.hasComments(formatted))
        assertFalse(formatted.contains("// 节点"))
        assertFalse(formatted.contains("/* 路由 */"))
        assertFalse(formatted.contains(",\n}"))
        val revalidated = MixinEditorValidator.validate(formatted, "mixin_pre.json")
        assertEquals(MixinValidationStatus.VALID, revalidated.status)
        assertEquals(2, revalidated.topLevelKeys)
    }

    @Test
    fun format_preservesUrlStringsAndUnicodeAndIsIdempotent() {
        val content = """{"url":"https://example.com/a//b","name":"中文节点","flag":true}"""

        val formatted = MixinEditorValidator.format(content)

        assertTrue(formatted.contains("\"url\": \"https://example.com/a//b\""))
        assertTrue(formatted.contains("\"name\": \"中文节点\""))
        assertEquals(formatted, MixinEditorValidator.format(formatted))
        assertFalse(MixinEditorValidator.hasComments(formatted))
    }
}
