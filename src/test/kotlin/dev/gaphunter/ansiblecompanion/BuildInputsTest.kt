package dev.gaphunter.ansiblecompanion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * With the build cache on, a test that reads a file Gradle doesn't know about can pass on a result from an earlier run
 * after that file changed. Every repository file a test opens by a literal path has to be an input of the test task.
 * Files under src/main reach the tests through the classpath, which already is one.
 */
class BuildInputsTest {

    private fun declaredInputs(build: String): Set<String> =
        Regex("""inputs\.(?:files|dir)\(([^)]*)\)""").findAll(build)
            .flatMap { call -> Regex(""""([^"]+)"""").findAll(call.groupValues[1]).map { it.groupValues[1] } }
            .toSet()

    /** The repository entry a test path belongs to, or null when the path isn't one Gradle has to watch. */
    private fun entryOf(path: String): String? = when {
        path.startsWith("src/main/") -> null
        path.startsWith("src/test/testData") -> "src/test/testData"
        else -> path.substringBefore('/').takeIf { it.isNotEmpty() && it != "." && it != ".." && it != "src" && File(it).exists() }
    }

    private fun readByTests(sources: Sequence<String>): Set<String> =
        sources.flatMap { text -> Regex("""File\("([^"$]+)""").findAll(text).map { it.groupValues[1] } }
            .mapNotNull { entryOf(it) }
            .toSet()

    @Test
    fun `every repository file a test reads is an input of the test task`() {
        val sources = File("src/test/kotlin").walk().filter { it.isFile && it.extension == "kt" }.map { it.readText() }
        val read = readByTests(sources)
        assertTrue("found no file read by a test, so the scan is broken: $read", read.contains("README.md"))
        assertEquals(emptySet<String>(), read - declaredInputs(File("build.gradle.kts").readText()))
    }

    @Test
    fun `the scan finds a missing input and accepts a declared one`() {
        val build = """inputs.files("README.md", "gradle.properties")""" + "\n" + """inputs.dir("demo")"""
        val test = """File("PRIVACY.md").readText(); File("demo/roles/x.yml"); File("README.md")"""
        assertEquals(setOf("PRIVACY.md"), readByTests(sequenceOf(test)) - declaredInputs(build))
        assertEquals(emptySet<String>(), readByTests(sequenceOf("""File("README.md")""")) - declaredInputs(build))
    }

    @Test
    fun `classpath files, temporary names and templated paths are not inputs`() {
        val test = """File("src/main/resources/META-INF/plugin.xml"); File("blob.yml"); File("."); File("../x"); File("${'$'}dir/x")"""
        assertEquals(emptySet<String>(), readByTests(sequenceOf(test)))
    }
}
