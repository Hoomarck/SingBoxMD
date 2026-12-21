package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MixinMergerTest {
    private fun obj(text: String): JsonObject = RelaxedJson.parseToJsonElement(text).jsonObject

    @Test
    fun parse_acceptsLineBlockCommentsTrailingCommas_andPreservesSlashesInsideStrings() {
        val mixin = MixinMerger.parse(
            """
            {
              // line comment
              "url": "https://example.test/a//b",
              /* block comment */
              "nested": { "value": 7, },
            }
            """.trimIndent(),
            "unit-mixin",
        )
        assertEquals("https://example.test/a//b", mixin.getValue("url").jsonPrimitive.content)
        assertEquals(7, mixin.getValue("nested").jsonObject.getValue("value").jsonPrimitive.int)
        assertTrue(MixinMerger.parse("  \n // only comment\n").isEmpty())
        assertThrows(ConfigSyntaxException::class.java) { MixinMerger.parse("[1,2,3]") }
        assertThrows(ConfigSyntaxException::class.java) { MixinMerger.parse("{ broken") }
    }

    @Test
    fun merge_preOverridesAndPostOnlyFillsMissing_withoutMutatingInputs() {
        val target = obj("""{"log":{"level":"info","keep":true},"scalar":"old","replaceMe":1,"existing":"base"}""")
        val pre = obj("""{"log":{"level":"debug"},"scalar":"new","replaceMe":{"now":"object"},"nullIgnored":null,"newScalar":false}""")
        val afterPre = MixinMerger.merge(target, pre, prepend = true)
        assertEquals("debug", afterPre.getValue("log").jsonObject.getValue("level").jsonPrimitive.content)
        assertTrue(afterPre.getValue("log").jsonObject.getValue("keep").jsonPrimitive.boolean)
        assertEquals("new", afterPre.getValue("scalar").jsonPrimitive.content)
        assertEquals("object", afterPre.getValue("replaceMe").jsonObject.getValue("now").jsonPrimitive.content)
        assertFalse(afterPre.containsKey("nullIgnored"))
        assertFalse(afterPre.getValue("newScalar").jsonPrimitive.boolean)
        assertEquals("old", target.getValue("scalar").jsonPrimitive.content)
        assertEquals(1, target.getValue("replaceMe").jsonPrimitive.int)

        val post = obj("""{"log":{"level":"error","output":"post.log"},"scalar":"ignored","existing":"postMustNotWin","absent":"filled","replaceMe":42,"new":"added","ignoredNull":null}""")
        val afterPost = MixinMerger.merge(afterPre, post, prepend = false)
        assertEquals("debug", afterPost.getValue("log").jsonObject.getValue("level").jsonPrimitive.content)
        assertEquals("post.log", afterPost.getValue("log").jsonObject.getValue("output").jsonPrimitive.content)
        assertEquals("new", afterPost.getValue("scalar").jsonPrimitive.content)
        assertEquals("base", afterPost.getValue("existing").jsonPrimitive.content)
        assertEquals("filled", afterPost.getValue("absent").jsonPrimitive.content)
        assertEquals("added", afterPost.getValue("new").jsonPrimitive.content)
        assertEquals("object", afterPost.getValue("replaceMe").jsonObject.getValue("now").jsonPrimitive.content)
        assertFalse(afterPost.containsKey("ignoredNull"))
    }

    @Test
    fun taggedArrays_preInsertsNewTagsInReverse_andBothSidesReplaceInPlace() {
        val target = obj(
            """{"outbounds":[{"type":"selector","tag":"g"},{"type":"socks","tag":"old","port":1},{"type":"direct","tag":"direct"}]}""",
        )
        val pre = obj("""{"outbounds":[{"tag":"A","v":1},{"tag":"B","v":2},{"tag":"old","port":2}]}""")
        val afterPre = MixinMerger.merge(target, pre, prepend = true)
        assertEquals(listOf("B", "A", "g", "old", "direct"), tags(afterPre))
        val oldAfterPre = afterPre.getValue("outbounds").jsonArray[3].jsonObject
        assertEquals(2, oldAfterPre.getValue("port").jsonPrimitive.int)

        val post = obj("""{"outbounds":[{"tag":"g","v":9},{"tag":"C","v":3},{"tag":"old","port":3}]}""")
        val afterPost = MixinMerger.merge(afterPre, post, prepend = false)
        assertEquals(listOf("B", "A", "g", "old", "direct", "C"), tags(afterPost))
        assertEquals(9, afterPost.getValue("outbounds").jsonArray[2].jsonObject.getValue("v").jsonPrimitive.int)
        assertEquals(3, afterPost.getValue("outbounds").jsonArray[3].jsonObject.getValue("port").jsonPrimitive.int)
    }

    @Test
    fun untaggedArrays_prependInOrder_appendInOrder_andCloneWhenTargetMissing() {
        val target = obj("""{"route":{"rules":[{"id":"base1"},{"id":"base2"}]}}""")
        val pre = obj("""{"route":{"rules":[{"id":"p1"},{"id":"p2"}]},"newArray":[1,2,3]}""")
        val afterPre = MixinMerger.merge(target, pre, prepend = true)
        assertEquals(listOf("p1", "p2", "base1", "base2"), ids(afterPre.getValue("route").jsonObject.getValue("rules").jsonArray))
        assertEquals(listOf(1, 2, 3), afterPre.getValue("newArray").jsonArray.map { it.jsonPrimitive.int })

        val post = obj("""{"route":{"rules":[{"id":"q1"},{"id":"q2"}]}}""")
        val afterPost = MixinMerger.merge(afterPre, post, prepend = false)
        assertEquals(
            listOf("p1", "p2", "base1", "base2", "q1", "q2"),
            ids(afterPost.getValue("route").jsonObject.getValue("rules").jsonArray),
        )
        assertEquals(listOf("base1", "base2"), ids(target.getValue("route").jsonObject.getValue("rules").jsonArray))
    }

    private fun tags(root: JsonObject): List<String> =
        root.getValue("outbounds").jsonArray.map { it.jsonObject.getValue("tag").jsonPrimitive.content }

    private fun ids(array: JsonArray): List<String> = array.map { it.jsonObject.getValue("id").jsonPrimitive.content }
}
