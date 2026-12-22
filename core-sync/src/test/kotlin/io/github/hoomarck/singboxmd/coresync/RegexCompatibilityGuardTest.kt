package io.github.hoomarck.singboxmd.coresync

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Android's java.util.regex.Pattern is backed by ICU, not the OpenJDK engine.
 * JVM-only Unicode flag syntax and Java-specific Unicode block properties
 * can throw PatternSyntaxException while a companion object is initialized.
 * Explicit ICU-compatible classes such as [\s\p{Z}] and [\d\p{Nd}] are the
 * supported way to express Unicode whitespace and decimal digits.
 */
class RegexCompatibilityGuardTest {
    private val modules = listOf("core-config", "core-sync", "app")
    private val inlineUnicodeFlag = "(?" + "U)"
    private val unicodeCharacterClassFlag = listOf("UNICODE", "CHARACTER", "CLASS").joinToString("_")
    private val javaBlockIsProperty = "\\p{" + "Is"
    private val javaBlockInProperty = "\\p{" + "In"
    private val javaPackageProperty = "\\p{" + "java"

    @Test
    fun regexSources_avoidJvmOnlyUnicodeSyntaxRejectedByAndroidIcu() {
        val root = repositoryRoot()
        val sourceFiles = modules.flatMap { module ->
            File(root, module).walkTopDown()
                .onEnter { directory -> directory.name !in setOf("build", ".gradle", ".kotlin") }
                .filter { file -> file.isFile && (file.extension == "kt" || file.name.endsWith(".kts")) }
                .toList()
        }
        assertTrue("Expected Kotlin sources in $root, found ${sourceFiles.size}", sourceFiles.size > 20)

        val forbidden = listOf(
            inlineUnicodeFlag,
            unicodeCharacterClassFlag,
            javaBlockIsProperty,
            javaBlockInProperty,
            javaPackageProperty,
        )
        val violations = ArrayList<String>()
        for (file in sourceFiles) {
            file.readLines().forEachIndexed { index, line ->
                val hit = forbidden.firstOrNull { token -> line.contains(token) }
                if (hit != null) {
                    violations.add("${file.relativeTo(root)}:${index + 1}: forbidden JVM-only regex token '$hit'")
                }
            }
        }
        assertTrue(
            "Regex sources must stay compatible with both the JVM and Android ICU:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun repositoryRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile &&
                File(current, "core-config").isDirectory &&
                File(current, "core-sync").isDirectory &&
                File(current, "app").isDirectory
            ) {
                return current
            }
            current = current.parentFile
        }
        error("Unable to locate SingboxMD repository root from ${System.getProperty("user.dir")}")
    }
}
