package dev.gaphunter.ansiblecompanion

import dev.gaphunter.ansiblecompanion.fixes.FixAllSafetyFindingsInFile
import dev.gaphunter.ansiblecompanion.report.SafetyBaseline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The README splits the features the way the plugin does: the nine safety checks are free, and the quick fixes, the
 * project safety report and the safety baseline are Pro, named the way the IDE shows them.
 */
class ReadmeFeatureTiersTest {

    private val readme = File("README.md").readText().replace("\r\n", "\n")
    private val xml = File("src/main/resources/META-INF/plugin.xml").readText()

    /** The text under [heading] up to the next heading of the same or a higher level, or null when there is none. */
    private fun section(text: String, heading: String): String? {
        val match = Regex("""(?m)^${Regex.escape(heading)}[ \t]*$""").find(text) ?: return null
        val level = heading.takeWhile { it == '#' }.length
        val next = Regex("""(?m)^#{1,$level} """).find(text, match.range.last + 1)?.range?.first ?: text.length
        return text.substring(match.range.last + 1, next)
    }

    private fun menuText(attribute: String, id: String): String =
        Regex("""<$attribute\s+id="${Regex.escape(id)}"[^>]*?\stext="([^"]+)"""", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1) ?: error("plugin.xml has no $attribute $id with a text")

    @Test
    fun `the safety checks have a free section of their own`() {
        val free = section(readme, FREE_CHECKS)
        assertNotNull("the README has no '$FREE_CHECKS' section", free)
        listOf("CVE-2021-20191", "CVE-2024-8775", "validate_certs", "pipefail", "mode: 755", "state: latest", "version: HEAD", "content")
            .forEach { assertTrue("the free section doesn't describe $it", free!!.contains(it)) }
    }

    @Test
    fun `nothing in the README calls the safety checks Pro`() {
        assertFalse("the README links 'Safety checks (Pro)'", readme.contains("Safety checks (Pro)"))
        assertFalse("the README says the checks are a paid tier", readme.contains("All available as an optional paid tier"))
        val pro = section(readme, PRO)
        assertNotNull("the README has no '$PRO' section", pro)
        listOf("CVE-2021-20191", "pipefail", "Security hygiene checks")
            .forEach { assertFalse("the Pro section still describes the check $it", pro!!.contains(it)) }
    }

    @Test
    fun `the Pro section names the quick fixes, the report and the baseline as the IDE shows them`() {
        val pro = section(readme, PRO)!!
        listOf(
            FixAllSafetyFindingsInFile.TEXT,
            menuText("group", "AnsibleCompanion.SafetyReport"),
            menuText("action", "AnsibleCompanion.SaveSafetyBaseline"),
            SafetyBaseline.FILE_NAME,
            "SARIF 2.1.0",
            "Markdown",
            "no_log: true",
            "validate_certs: true",
        ).forEach { assertTrue("the Pro section doesn't name $it", pro.contains(it)) }
    }

    /** Finding kinds the annotator reports: the string kinds of every detector it calls. */
    private fun checkedKinds(): Set<String> {
        val annotator = File("$MAIN/security/AnsibleSecurityAnnotator.kt").readText()
        val detectors = Regex("""(\w+Detector)\.check\(""").findAll(annotator).map { it.groupValues[1] }.toSet()
        assertEquals("the annotator calls nine detectors, found $detectors", 9, detectors.size)
        return detectors.flatMap { name ->
            val kinds = KIND.findAll(File("$MAIN/security/$name.kt").readText()).map { it.groupValues[1] }.toSet() - "UNUSED_PARAMETER"
            assertEquals("$name reports one kind, found $kinds", 1, kinds.size)
            kinds
        }.toSet()
    }

    /** Finding kinds with a quick fix: the kinds [dev.gaphunter.ansiblecompanion.fixes.SafetyFixPlanner.plan] handles, plus the mode choices. */
    private fun fixedKinds(): Set<String> {
        val planner = File("$MAIN/fixes/SafetyFixPlanner.kt").readText()
        val plan = planner.substringAfter("fun plan(", "").substringBefore("else -> null", "")
        assertTrue("SafetyFixPlanner.plan is not where this test reads it", plan.isNotEmpty())
        val choices = Regex("""const val RISKY_FILE_PERMISSIONS = "([A-Z_]+)"""").find(planner)?.groupValues?.get(1)
        assertNotNull("SafetyFixPlanner no longer offers mode choices", choices)
        return KIND.findAll(plan).map { it.groupValues[1] }.toSet() + choices!!
    }

    @Test
    fun `the public texts give the number of checks with a quick fix that the code has`() {
        val checked = checkedKinds()
        val fixed = fixedKinds()
        assertTrue("a fixed kind no check reports: ${fixed - checked}", checked.containsAll(fixed))
        val phrase = "${NUMBER_WORDS[fixed.size]} of the ${NUMBER_WORDS[checked.size]}"
        val intro = readme.substringBefore("\n## ")
        val changelog = File("CHANGELOG.md").readText().replace("\r\n", "\n")
        // The versions go from the newest down, and the entry moves from [Unreleased] to its version at the release.
        val newestCount = Regex("""quick\s+fixes\s+for\s+(\w+\s+of\s+the\s+\w+)""", RegexOption.IGNORE_CASE).find(changelog)
        assertNotNull("CHANGELOG.md doesn't say how many checks have a quick fix", newestCount)
        assertEquals("the newest count in CHANGELOG.md", phrase, newestCount!!.groupValues[1].replace(Regex("\\s+"), " ").lowercase())
        val description = xml.substringAfter("<description>", "").substringBefore("</description>", "")
        mapOf(
            "the README opening" to intro,
            "the README free section" to section(readme, FREE_CHECKS)!!,
            "the plugin.xml description" to description,
        ).forEach { (where, text) ->
            assertTrue("$where doesn't say quick fixes for '$phrase'", Regex("""quick fixes[^.]*\b${Regex.escape(phrase)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(text.replace('\n', ' ')))
        }
        listOf("quick fixes for them", "quick fixes\nfor them", "five of the safety checks").forEach {
            assertFalse("the README says '$it'", readme.contains(it))
            assertFalse("plugin.xml says '$it'", xml.contains(it))
            assertFalse("CHANGELOG.md says '$it'", changelog.contains(it))
        }
    }

    @Test
    fun `a section ends at the next heading of its level or above, not at a deeper one`() {
        val text = "# T\n\n## A\n\none\n\n### A.1\n\ntwo\n\n## B\n\nthree\n"
        assertEquals("\n\none\n\n### A.1\n\ntwo\n\n", section(text, "## A"))
        assertEquals("\n\ntwo\n\n", section(text, "### A.1"))
        assertEquals("\n\nthree\n", section(text, "## B"))
        assertNull(section(text, "## C"))
        assertNull("a heading has to be the whole line", section("## AB\n", "## A"))
    }

    private companion object {
        const val FREE_CHECKS = "### Safety checks (free)"
        const val PRO = "## Ansible Companion Pro"
        const val MAIN = "src/main/kotlin/dev/gaphunter/ansiblecompanion"
        val KIND = Regex(""""([A-Z][A-Z0-9_]{4,})"""")
        val NUMBER_WORDS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
    }
}
