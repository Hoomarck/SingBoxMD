package io.github.hoomarck.singboxmd

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.ArrayDeque
import java.util.jar.JarFile
import java.util.zip.GZIPInputStream

/**
 * Bytecode-level Android API 29 gate.
 *
 * core-config and core-sync are pure JVM modules compiled against a desktop
 * JDK, so Android Lint's NewApi analysis never sees their calls. This test
 * disassembles every compiled runtime class in the three modules with javap
 * and rejects any java.* method reference that is not part of the Java 8 API
 * snapshot (which Android API 29 supports). It catches Files.readString,
 * Files.writeString, InputStream.readAllBytes/transferTo, Stream.toList,
 * List.of, HexFormat, etc. before they can become NoSuchMethodError on device.
 */
class AndroidApi29BytecodeGuardTest {
    private data class ApiClass(
        val superName: String?,
        val interfaces: List<String>,
        val methods: MutableSet<String>,
    )

    private class Java8ApiSnapshot {
        val classes = HashMap<String, ApiClass>()

        fun allows(owner: String, signature: String): Boolean {
            val queue = ArrayDeque<String>()
            val visited = HashSet<String>()
            queue.add(owner)
            while (queue.isNotEmpty()) {
                val name = queue.removeFirst()
                if (!visited.add(name)) continue
                val info = classes[name] ?: continue
                if (signature in info.methods) return true
                info.superName?.let(queue::add)
                queue.addAll(info.interfaces)
            }
            return false
        }
    }

    private data class ModuleClasses(val name: String, val entry: File)

    @Test
    fun compiledRuntimeBytecode_usesOnlyJava8ApisAvailableOnAndroidApi29() {
        val root = repositoryRoot()
        val snapshot = loadJava8Snapshot(root)
        val modules = listOf(
            ModuleClasses(
                "core-config",
                findCompiledEntry(
                    root,
                    "io/github/hoomarck/singboxmd/coreconfig/JvmFileCompat.class",
                    "core-config/build/classes/kotlin/main",
                    "core-config/build/libs/core-config.jar",
                ),
            ),
            ModuleClasses(
                "core-sync",
                findCompiledEntry(
                    root,
                    "io/github/hoomarck/singboxmd/coresync/FileSupport.class",
                    "core-sync/build/classes/kotlin/main",
                    "core-sync/build/libs/core-sync.jar",
                ),
            ),
            ModuleClasses(
                "app",
                findCompiledEntry(
                    root,
                    "io/github/hoomarck/singboxmd/MainActivity.class",
                    "app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes",
                    "app/build/intermediates/compile_app_classes_jar/debug/bundleDebugClassesToCompileJar/classes.jar",
                    "app/build/intermediates/runtime_app_classes_jar/debug/bundleDebugClassesToRuntimeJar/classes.jar",
                ),
            ),
        )
        val javap = locateJavap()
        val violations = ArrayList<String>()
        var totalReferences = 0
        val counts = LinkedHashMap<String, Int>()

        for (module in modules) {
            val classNames = runtimeClassNames(module.entry)
            assertTrue("No compiled classes found for ${module.name} in ${module.entry}", classNames.size > 5)
            var moduleReferences = 0
            for (batch in classNames.chunked(60)) {
                val command = ArrayList<String>()
                command.add(javap.absolutePath)
                command.add("-p")
                command.add("-c")
                command.add("-classpath")
                command.add(module.entry.absolutePath)
                command.addAll(batch)
                val process = ProcessBuilder(command).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val exit = process.waitFor()
                if (exit != 0) fail("javap failed for ${module.name} (exit $exit):\n$output")
                var currentClass = "?"
                for (line in output.lineSequence()) {
                    if (line.isNotEmpty() && !line.startsWith(" ")) {
                        Regex("""(?:class|interface|enum) ([\w.$]+)""").find(line)?.let {
                            currentClass = it.groupValues[1]
                        }
                    }
                    val reference = JAVA_METHOD_REFERENCE.find(line) ?: continue
                    val ownerAndMethod = reference.groupValues[1]
                    val owner = ownerAndMethod.substringBeforeLast('.')
                    val method = ownerAndMethod.substringAfterLast('.').trim('"')
                    val descriptor = reference.groupValues[2]
                    moduleReferences++
                    totalReferences++
                    if (!snapshot.allows(owner, method + descriptor)) {
                        violations.add("${module.name}: $currentClass -> $owner.$method:$descriptor")
                    }
                }
            }
            counts[module.name] = moduleReferences
        }

        assertTrue("Expected a meaningful number of Java API references, got $totalReferences", totalReferences > 100)
        assertTrue(
            "Java 9+ APIs found in Android runtime bytecode (Java8 refs scanned: $counts):\n" +
                violations.distinct().joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun runtimeClassNames(entry: File): List<String> {
        val prefix = "io.github.hoomarck.singboxmd."
        return if (entry.isDirectory) {
            entry.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".class") }
                .map { it.relativeTo(entry).path.removeSuffix(".class").replace(File.separatorChar, '.') }
                .filter { it.startsWith(prefix) }
                .toList()
        } else {
            JarFile(entry).use { jar ->
                jar.entries().asSequence()
                    .map { it.name }
                    .filter { it.startsWith("io/github/hoomarck/singboxmd/") && it.endsWith(".class") }
                    .map { it.removeSuffix(".class").replace('/', '.') }
                    .toList()
            }
        }
    }

    private fun findCompiledEntry(root: File, markerClass: String, vararg fallbacks: String): File {
        val classpath = System.getProperty("java.class.path").orEmpty().split(File.pathSeparator)
        val candidates = classpath.map(::File) + fallbacks.map { File(root, it) }
        return candidates.firstOrNull { containsClass(it, markerClass) }
            ?: error("Unable to locate compiled classes containing $markerClass. Checked: ${candidates.map { it.absolutePath }}")
    }

    private fun containsClass(entry: File, markerClass: String): Boolean {
        return when {
            entry.isDirectory -> File(entry, markerClass).isFile
            entry.isFile && entry.name.endsWith(".jar") -> runCatching {
                JarFile(entry).use { it.getJarEntry(markerClass) != null }
            }.getOrDefault(false)

            else -> false
        }
    }

    private fun locateJavap(): File {
        val executable = if (File.separatorChar == '\\') "javap.exe" else "javap"
        val homes = listOfNotNull(
            System.getProperty("java.home"),
            System.getenv("JAVA_HOME"),
        ).distinct()
        return homes.map { File(it, "bin/$executable") }.firstOrNull { it.isFile }
            ?: error("javap not found under java.home=${System.getProperty("java.home")} or JAVA_HOME=${System.getenv("JAVA_HOME")}")
    }

    private fun loadJava8Snapshot(root: File): Java8ApiSnapshot {
        val file = File(root, "tools/android-api29-java8-api.txt.gz")
        assertTrue("Missing Java 8 API snapshot: $file", file.isFile)
        val snapshot = Java8ApiSnapshot()
        GZIPInputStream(file.inputStream().buffered()).bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line.startsWith("#")) continue
                when {
                    line.startsWith("C\t") -> {
                        val parts = line.split('\t', limit = 4)
                        val owner = parts[1]
                        val superName = parts[2].takeUnless { it == "-" }
                        val interfaces = parts.getOrElse(3) { "" }.split(',').filter { it.isNotEmpty() }
                        snapshot.classes[owner] = ApiClass(superName, interfaces, HashSet())
                    }

                    line.startsWith("M\t") -> {
                        val parts = line.split('\t', limit = 3)
                        snapshot.classes.getOrPut(parts[1]) { ApiClass(null, emptyList(), HashSet()) }
                            .methods.add(parts[2])
                    }
                }
            }
        }
        assertTrue("Java 8 API snapshot is unexpectedly small", snapshot.classes.size > 3000)
        return snapshot
    }

    private fun repositoryRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "tools").isDirectory) return current
            current = current.parentFile
        }
        error("Unable to locate repository root from ${System.getProperty("user.dir")}")
    }

    private companion object {
        val JAVA_METHOD_REFERENCE = Regex("""// (?:Interface)?Method (java/[^:]+):(\S+)""")
    }
}
