package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class RuntimeConfigBuilderTest {
    @get:Rule
    val temporaryFolder: TemporaryFolder = TemporaryFolder()

    @Test
    fun invalidPreMixin_andMissingPostMixin_areSkippedWithNotes_andComposeDoesNotWrite() {
        val filesDir = temporaryFolder.newFolder("resilient").toPath()
        Files.writeString(filesDir.resolve("mixin_pre.json"), "{ broken", StandardCharsets.UTF_8)
        val builder = RuntimeConfigBuilder()
        val result = builder.compose(
            """{"outbounds":[{"type":"direct","tag":"direct"}]}""",
            RuntimeConfigOptions(
                filesDir = filesDir,
                kernelVersion = KernelVersion(1, 14, 10),
                tunEnabled = false,
                enablePreMixin = true,
                enablePostMixin = true,
            ),
        )
        assertTrue(result.notes.any { it.contains("前置") && it.contains("解析失败") })
        assertTrue(result.notes.any { it.contains("后置") && it.contains("未找到") })
        assertFalse("compose must be side-effect free", Files.exists(result.path))
        val outbounds = result.config.getValue("outbounds").jsonArray
        assertEquals(1, outbounds.size)
        assertEquals("direct", outbounds[0].jsonObject.getValue("tag").jsonPrimitive.content)
    }

    @Test
    fun buildFromFile_readsMixinFiles_writesRunningConfig_andLeavesSourcesUntouched() {
        val filesDir = temporaryFolder.newFolder("build-from-file").toPath()
        val profilePath = filesDir.resolve("config.json")
        val prePath = filesDir.resolve("mixin_pre.json")
        val postPath = filesDir.resolve("mixin_post.json")
        val profileText = "{\"outbounds\":[{\"type\":\"direct\",\"tag\":\"direct\"}]}\n"
        val preText = "{ // pre mixin\n  \"log\": { \"level\": \"debug\" }\n}\n"
        val postText = "{\"log\":{\"output\":\"post.log\"}}\n"
        Files.writeString(profilePath, profileText, StandardCharsets.UTF_8)
        Files.writeString(prePath, preText, StandardCharsets.UTF_8)
        Files.writeString(postPath, postText, StandardCharsets.UTF_8)

        val options = RuntimeConfigOptions(
            filesDir = filesDir,
            kernelVersion = KernelVersion(1, 14, 10),
            tunEnabled = false,
            enablePreMixin = true,
            enablePostMixin = true,
        )
        val builder = RuntimeConfigBuilder()
        val result = builder.buildFromFile(profilePath, options)
        val log = result.config.getValue("log").jsonObject
        assertEquals("debug", log.getValue("level").jsonPrimitive.content)
        assertEquals("post.log", log.getValue("output").jsonPrimitive.content)
        assertEquals(filesDir.resolve("running_config.json").toAbsolutePath().normalize(), result.path)
        assertTrue(Files.isRegularFile(result.path))
        assertEquals(result.json, Files.readString(result.path, StandardCharsets.UTF_8))
        assertEquals(profileText, Files.readString(profilePath, StandardCharsets.UTF_8))
        assertEquals(preText, Files.readString(prePath, StandardCharsets.UTF_8))
        assertEquals(postText, Files.readString(postPath, StandardCharsets.UTF_8))
        assertFalse(Files.exists(result.path.resolveSibling("running_config.json.tmp")))
    }

    @Test
    fun invalidProfileRoot_throwsConfigSyntaxException() {
        val builder = RuntimeConfigBuilder()
        assertThrows(ConfigSyntaxException::class.java) { builder.parseConfig("[]") }
        assertThrows(ConfigSyntaxException::class.java) { builder.parseConfig("{ broken") }
        assertEquals(KernelVersion(1, 15, 0), KernelVersion.parse("sing-box version 1.15.0-beta.4"))
        assertThrows(IllegalArgumentException::class.java) { KernelVersion.parse("unknown") }
    }
}
