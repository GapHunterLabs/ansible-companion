package dev.gaphunter.ansiblecompanion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Text anyone can read in this repository has no long dash (U+2014) and no short dash (U+2013): the documents at the
 * top of the repository, the build scripts, the issue templates and workflows, the demo project, the plugin descriptor
 * and every file under src, comments included, since GitHub shows them too. A test that has to name a dash builds it
 * with Char(0x2014) or Char(0x2013).
 */
class PublicTextDashesTest {

    private val longDash = Char(0x2014)
    private val shortDash = Char(0x2013)

    private val textExtensions = setOf("md", "kt", "kts", "xml", "html", "properties", "json", "yml", "yaml", "txt", "j2", "cfg", "ini")

    /** "path:line" for every line of [text] that holds a long or a short dash. */
    private fun dashLines(path: String, text: String): List<String> =
        text.lines().mapIndexedNotNull { i, line -> if (line.contains(longDash) || line.contains(shortDash)) "$path:${i + 1}" else null }

    private fun isText(file: File) = file.isFile && file.extension.lowercase() in textExtensions

    private fun publicTextFiles(): List<File> {
        val documents = listOf(
            File("README.md"), File("CHANGELOG.md"), File("KNOWN_ISSUES.md"), File("PRIVACY.md"), File("SECURITY.md"),
            File("build.gradle.kts"), File("settings.gradle.kts"), File("gradle.properties"),
        )
        val trees = listOf(File(".github"), File("demo"), File("src")).flatMap { root -> root.walk().filter(::isText).toList() }
        return documents + trees
    }

    @Test
    fun `no public text in the repository has a long or a short dash`() {
        val files = publicTextFiles()
        val paths = files.map { it.invariantSeparatorsPath }.toSet()
        listOf(
            "README.md", "CHANGELOG.md", "KNOWN_ISSUES.md", ".github/ISSUE_TEMPLATE/bug_report.yml",
            "src/main/resources/META-INF/plugin.xml",
            "src/main/kotlin/dev/gaphunter/ansiblecompanion/vault/AnsibleVaultCipher.kt",
            "src/test/kotlin/dev/gaphunter/ansiblecompanion/PublicTextDashesTest.kt",
        ).forEach { assertTrue("the scan doesn't reach $it, so it is broken", it in paths) }
        val found = files.flatMap { dashLines(it.invariantSeparatorsPath, it.readText()) }
        assertEquals("lines with a long or a short dash", emptyList<String>(), found)
    }

    @Test
    fun `a long or a short dash is found on its own line`() {
        val text = "first line\nsecond $longDash line\nthird - fourth\n$shortDash\nlast"
        assertEquals(listOf("x.md:2", "x.md:4"), dashLines("x.md", text))
        assertEquals(listOf("x.md:1"), dashLines("x.md", "$longDash$shortDash"))
    }

    @Test
    fun `a hyphen, a double hyphen, a minus sign and an empty text are not dashes`() {
        assertEquals(emptyList<String>(), dashLines("x.md", "a - b -- c ${Char(0x2212)} d ${Char(0x2010)} e"))
        assertEquals(emptyList<String>(), dashLines("x.md", ""))
    }

    @Test
    fun `only text files are read`() {
        val dir = kotlin.io.path.createTempDirectory("dashes").toFile()
        try {
            val markdown = File(dir, "notes.MD").apply { writeText("x") }
            val gif = File(dir, "clip.gif").apply { writeBytes(byteArrayOf(0x47, 0x49, 0x46)) }
            val noExtension = File(dir, "LICENSE").apply { writeText("x") }
            assertTrue(isText(markdown))
            assertTrue(!isText(gif))
            assertTrue(!isText(noExtension))
            assertTrue("a folder", !isText(dir))
        } finally {
            dir.deleteRecursively()
        }
    }
}
