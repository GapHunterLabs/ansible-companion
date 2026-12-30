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
    }
}
