package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Automatically consumes every case listed in docs/golden-fixtures/manifest.json.
 * The fixture files are read-only inputs; no expected JSON is rewritten here.
 */
@RunWith(Parameterized::class)
class GoldenConfigTest(
    private val caseId: String,
    private val caseRelativePath: String,
) {
    @get:Rule
    val temporaryFolder: TemporaryFolder = TemporaryFolder()

    @Test
    fun goldenConfigMatchesExpected() {
        val fixtureRoot = locateRepoRoot().resolve("docs/golden-fixtures")
        val casePath = fixtureRoot.resolve(caseRelativePath)
        val case = RelaxedJson.parseToJsonElement(readUtf8(casePath)).jsonObject
        val inputs = case.getValue("inputs").jsonObject
        val optionJson = inputs.getValue("options").jsonObject

        val filesDir = temporaryFolder.newFolder("files").toPath().toAbsolutePath().normalize()
        val normalizedFilesDir = filesDir.toString().replace('\\', '/')
        stageListedFiles(filesDir, inputs["files"]?.jsonArray)

        val profile = RelaxedJson.parseToJsonElement(
            readUtf8(casePath.parent.resolve(inputs.getValue("profile").jsonPrimitive.content)),
        ).jsonObject
        val preMixin = inputs["mixinPre"]?.jsonPrimitive?.contentOrNull?.let {
            readUtf8(casePath.parent.resolve(it))
        }
        val postMixin = inputs["mixinPost"]?.jsonPrimitive?.contentOrNull?.let {
            readUtf8(casePath.parent.resolve(it))
        }
        val tunJson = optionJson.getValue("tun").jsonObject
        val savedNodes = optionJson["lastSelectedNodes"]?.jsonObject?.mapValues { (_, value) ->
            value.jsonPrimitive.content
        } ?: emptyMap()

        val options = RuntimeConfigOptions(
            filesDir = filesDir,
            kernelVersion = KernelVersion.parse(case.getValue("kernelVersion").jsonPrimitive.content),
            tunEnabled = optionJson.getValue("tunEnabled").jsonPrimitive.content.toBooleanStrict(),
            enableIpv6 = optionJson.getValue("enableIpv6").jsonPrimitive.content.toBooleanStrict(),
            enablePreMixin = optionJson.getValue("enablePreMixin").jsonPrimitive.content.toBooleanStrict(),
            enablePostMixin = optionJson.getValue("enablePostMixin").jsonPrimitive.content.toBooleanStrict(),
            clashMode = optionJson.getValue("clashMode").jsonPrimitive.content,
            localProxyEnabled = optionJson.getValue("localProxyEnabled").jsonPrimitive.content.toBooleanStrict(),
            tun = TunOptions(
                mtu = tunJson.getValue("mtu").jsonPrimitive.content.toInt(),
                autoRoute = tunJson.getValue("autoRoute").jsonPrimitive.content.toBooleanStrict(),
                strictRoute = tunJson.getValue("strictRoute").jsonPrimitive.content.toBooleanStrict(),
                // Pre-stack fixtures deliberately omit this key and lock the
                // legacy "no stack" JSON; production TunOptions defaults to gVisor.
                stack = tunJson["stack"]?.jsonPrimitive?.contentOrNull ?: "",
            ),
            lastSelectedNodes = savedNodes,
        )

        val result = RuntimeConfigBuilder().build(profile, options, preMixin, postMixin)

        val expectedRelative = case.getValue("expected").jsonObject.getValue("runningConfig").jsonPrimitive.content
        val expectedText = readUtf8(casePath.parent.resolve(expectedRelative))
            .replace("{{FILES_DIR}}", normalizedFilesDir)
        val expected = RelaxedJson.parseToJsonElement(expectedText)

        assertJsonEquivalent("$", expected, result.config)
        assertTrue("running_config.json must exist", Files.isRegularFile(result.path))
        val persisted = RelaxedJson.parseToJsonElement(readUtf8(result.path))
        assertJsonEquivalent("$", expected, persisted)
        assertTrue("running_config.json must not be empty", Files.size(result.path) > 0L)
    }

    private fun stageListedFiles(filesDir: Path, listed: JsonArray?) {
        if (listed == null) return
        for (entry in listed) {
            val relative = entry.jsonPrimitive.content
            val target = filesDir.resolve(relative).normalize()
            require(target.startsWith(filesDir)) { "fixture file escapes filesDir: $relative" }
            target.parent?.let { Files.createDirectories(it) }
            val bytes = if (relative.endsWith(".srs", ignoreCase = true)) {
                byteArrayOf('S'.code.toByte(), 'R'.code.toByte(), 'S'.code.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
            } else {
                "{}\n".toByteArray(StandardCharsets.UTF_8)
            }
            Files.write(target, bytes)
        }
    }

    companion object {
        private fun locateRepoRoot(): Path {
            var current: Path? = Paths.get("").toAbsolutePath().normalize()
            while (current != null) {
                if (Files.isRegularFile(current.resolve("docs/golden-fixtures/manifest.json"))) return current
                current = current.parent
            }
            error("Cannot locate repository root containing docs/golden-fixtures/manifest.json")
        }

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun fixtures(): List<Array<Any>> {
            val manifest = RelaxedJson.parseToJsonElement(
                readUtf8(locateRepoRoot().resolve("docs/golden-fixtures/manifest.json")),
            ).jsonObject
            val cases = manifest.getValue("cases").jsonArray
            check(cases.size == 8) { "Expected 8 Phase 1 Golden fixtures, found ${cases.size}" }
            return cases.map { element ->
                val item = element.jsonObject
                arrayOf<Any>(item.getValue("id").jsonPrimitive.content, item.getValue("path").jsonPrimitive.content)
            }
        }
    }
}

/** Structural comparison: object member order ignored, array order and values significant. */
internal fun assertJsonEquivalent(path: String, expected: JsonElement, actual: JsonElement) {
    when {
        expected is JsonNull || actual is JsonNull -> {
            if (expected !is JsonNull || actual !is JsonNull) {
                fail("$path: expected $expected but was $actual")
            }
        }

        expected is JsonObject && actual is JsonObject -> {
            assertEquals("$path: object keys differ", expected.keys, actual.keys)
            for (key in expected.keys) {
                assertJsonEquivalent("$path.$key", expected.getValue(key), actual.getValue(key))
            }
        }

        expected is JsonArray && actual is JsonArray -> {
            assertEquals("$path: array length differs", expected.size, actual.size)
            for (index in expected.indices) {
                assertJsonEquivalent("$path[$index]", expected[index], actual[index])
            }
        }

        expected is JsonPrimitive && actual is JsonPrimitive -> {
            if (expected.isString || actual.isString) {
                assertEquals("$path: string value differs", expected.content, actual.content)
            } else {
                val expectedBoolean = expected.booleanOrNull
                val actualBoolean = actual.booleanOrNull
                if (expectedBoolean != null || actualBoolean != null) {
                    assertNotNull("$path: expected boolean but was $expected", expectedBoolean)
                    assertNotNull("$path: actual boolean but was $actual", actualBoolean)
                    assertEquals("$path: boolean differs", expectedBoolean, actualBoolean)
                } else {
                    assertEquals(
                        "$path: numeric value differs",
                        0,
                        BigDecimal(expected.content).compareTo(BigDecimal(actual.content)),
                    )
                }
            }
        }

        else -> fail("$path: JSON type differs (expected=$expected, actual=$actual)")
    }
}
