package dev.gaphunter.ansiblecompanion

import com.intellij.openapi.diagnostic.ErrorReportSubmitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The plugin registers the IDE's Marketplace error reporter, so the privacy policy has to say what the IDE sends with a
 * report and stop saying the plugin sends no crash reports. [PrivacyCheck] holds the rules; the tests below first break
 * a good pair of files in each way the rules must catch, then run the rules on the real files.
 */
class ErrorReportsPrivacyTest {

    private val goodXml = """
        <idea-plugin>
            <extensions defaultExtensionNs="com.intellij">
                <notificationGroup id="x" displayType="BALLOON"/>
                <errorHandler implementation="${PrivacyCheck.HANDLER}"/>
            </extensions>
        </idea-plugin>
    """.trimIndent()

    private val goodPrivacy = """
        # Privacy Policy: Ansible Companion

        ## What this plugin collects

        Nothing. The plugin sends no crash reports itself; the IDE can, as described under Error reports.

        ## Error reports

        Ansible Companion registers the IDE's standard JetBrains Marketplace error
        reporter. The plugin itself sends nothing.

        - It is sent when you choose to send it from the IDE's error dialog. IDE
          versions that offer automatic error reporting can also send it on their own.
        - It carries the error message and stack trace, the IDE, Java and operating
          system versions, the last IDE action you ran, an identifier of your IDE
          installation, and anything you write in the dialog.
        - It doesn't carry your JetBrains Account: the IDE adds the account's e-mail
          only when it is a @jetbrains.com address.
        - It is handled under JetBrains' privacy policy.

        ## Network access

        **None from the plugin.** A report, when it is sent, is sent by the IDE (see Error reports).
    """.trimIndent()

    private fun problems(xml: String = goodXml, privacy: String = goodPrivacy) = PrivacyCheck.problems(xml, privacy)

    private fun assertCaught(expected: String, found: List<String>) =
        assertTrue("expected a problem with \"$expected\", got $found", found.any { it.contains(expected) })

    @Test
    fun `a good descriptor and policy pass`() {
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun `the real plugin xml and privacy policy pass`() {
        val xml = File("src/main/resources/META-INF/plugin.xml").readText()
        val privacy = File("PRIVACY.md").readText()
        assertEquals(emptyList<String>(), PrivacyCheck.problems(xml, privacy))
    }

    @Test
    fun `the registered reporter is a platform error report submitter`() {
        val type = Class.forName(PrivacyCheck.HANDLER)
        assertTrue("$type isn't an ErrorReportSubmitter", ErrorReportSubmitter::class.java.isAssignableFrom(type))
    }

    @Test
    fun `a descriptor without the reporter is caught`() {
        assertCaught("registers 0 error handlers", problems(xml = goodXml.replace(Regex("""\s*<errorHandler[^>]*/>"""), "")))
    }

    @Test
    fun `a reporter registered twice is caught`() {
        val twice = goodXml.replace("</extensions>", """<errorHandler implementation="${PrivacyCheck.HANDLER}"/></extensions>""")
        assertCaught("registers 2 error handlers", problems(xml = twice))
    }

    @Test
    fun `a reporter of another class is caught`() {
        assertCaught("another class", problems(xml = goodXml.replace(PrivacyCheck.HANDLER, "com.example.Reporter")))
    }

    @Test
    fun `a reporter outside the platform extensions is caught`() {
        val outside = goodXml
            .replace(Regex("""\s*<errorHandler[^>]*/>"""), "")
            .replace("</idea-plugin>", """<extensions defaultExtensionNs="org.jetbrains"><errorHandler implementation="${PrivacyCheck.HANDLER}"/></extensions></idea-plugin>""")
        assertCaught("outside", problems(xml = outside))
    }

    @Test
    fun `a policy without the section is caught`() {
        val without = goodPrivacy.replace("## Error reports", "## Bug reports")
        assertCaught("no '## Error reports' section", problems(privacy = without))
    }

    @Test
    fun `a level three heading isn't the section`() {
        assertCaught("no '## Error reports' section", problems(privacy = goodPrivacy.replace("## Error reports", "### Error reports")))
    }

    @Test
    fun `a heading with a note after it is still the section`() {
        assertEquals(emptyList<String>(), problems(privacy = goodPrivacy.replace("## Error reports", "## Error reports (only if you send them)")))
    }

    @Test
    fun `a section that denies the reports is caught`() {
        val denying = goodPrivacy.replace("The plugin itself sends nothing.", "The plugin itself sends nothing. No error reports are kept.")
        assertCaught("denies", problems(privacy = denying))
    }

    @Test
    fun `each fact the section must state is required`() {
        for (phrase in PrivacyCheck.REQUIRED) {
            val missing = goodPrivacy.replace(Regex(phrase.split(" ").joinToString("""\s+""") { Regex.escape(it) }), "")
            assertCaught(phrase, problems(privacy = missing))
        }
    }

    @Test
    fun `a fact in another section doesn't count for this one`() {
        val moved = goodPrivacy.replace("@jetbrains.com address.", "address.") + "\n\nA @jetbrains.com address.\n"
        assertCaught("@jetbrains.com", problems(privacy = moved))
    }

    @Test
    fun `a policy that still says no crash reports is caught`() {
        val sentence = "The plugin sends no crash reports itself; the IDE can, as described under Error reports."
        assertTrue(goodPrivacy.contains(sentence))
        assertCaught("no crash reports", problems(privacy = goodPrivacy.replace(sentence, "No telemetry, no crash reports, no personal data.")))
        assertCaught("no crash reports", problems(privacy = goodPrivacy.replace(sentence, "No crash reports")))
    }

    @Test
    fun `no crash reports that points at the section passes`() {
        val pointing = goodPrivacy.replace(
            "The plugin sends no crash reports itself; the IDE can, as described under Error reports.",
            "The plugin sends no crash reports itself; the IDE can (see Error reports below).",
        )
        assertEquals(emptyList<String>(), problems(privacy = pointing))
    }

    @Test
    fun `a network section that says None for everything is caught`() {
        val bare = goodPrivacy.replace(Regex("""\*\*None from the plugin\.\*\*.*"""), "**None.** Ansible Companion makes zero network calls.")
        assertCaught("None from the plugin", problems(privacy = bare))
    }

    @Test
    fun `a network section that doesn't point at the reports is caught`() {
        val noLink = goodPrivacy.replace("(see Error reports)", "(see above)")
        assertCaught("doesn't point at Error reports", problems(privacy = noLink))
    }

    @Test
    fun `a policy without a network section is caught`() {
        assertCaught("no '## Network access' section", problems(privacy = goodPrivacy.substringBefore("## Network access")))
    }

    @Test
    fun `a long or short dash in the policy is caught`() {
        for (dash in listOf(Char(0x2014), Char(0x2013))) {
            assertCaught("dash", problems(privacy = goodPrivacy.replace("Privacy Policy:", "Privacy Policy $dash")))
        }
    }

    @Test
    fun `empty files give problems, not an exception`() {
        val found = PrivacyCheck.problems("", "")
        assertCaught("registers 0 error handlers", found)
        assertCaught("no '## Error reports' section", found)
        assertCaught("no '## Network access' section", found)
    }

    @Test
    fun `the last section of a file reaches its end`() {
        assertEquals("tail text", PrivacyCheck.section("# T\n\n## Error reports\n\ntail text\n", "Error reports")?.trim())
        assertEquals(null, PrivacyCheck.section("# T\n\n## Errors\n", "Error reports"))
    }
}

/** What the plugin descriptor and PRIVACY.md must say once the Marketplace error reporter is registered. */
internal object PrivacyCheck {

    const val HANDLER = "com.intellij.diagnostic.JetBrainsMarketplaceErrorReportSubmitter"

    /** Facts the "Error reports" section states, matched with any run of spaces or line breaks between words. */
    val REQUIRED = listOf(
        "The plugin itself sends nothing",
        "error dialog",
        "automatic error reporting",
        "stack trace",
        "operating system",
        "last IDE action",
        "identifier of your IDE installation",
        "JetBrains Account",
        "@jetbrains.com",
        "JetBrains' privacy policy",
    )

    private fun flat(text: String) = text.replace(Regex("""\s+"""), " ")

    /** The body of the level-two section whose heading starts with [heading], up to the next level-two heading. */
    fun section(text: String, heading: String): String? {
        val lines = text.lines()
        val start = lines.indexOfFirst { it == "## $heading" || it.startsWith("## $heading ") }
        if (start < 0) return null
        val end = (start + 1 until lines.size).firstOrNull { lines[it].startsWith("## ") } ?: lines.size
        return lines.subList(start + 1, end).joinToString("\n")
    }

    fun problems(xml: String, privacy: String): List<String> {
        val found = mutableListOf<String>()

        val handlers = Regex("""<errorHandler\s+implementation="([^"]*)"\s*/>""").findAll(xml).toList()
        if (handlers.size != 1) found += "plugin.xml registers ${handlers.size} error handlers, not 1"
        handlers.filter { it.groupValues[1] != HANDLER }.forEach { found += "plugin.xml registers another class: ${it.groupValues[1]}" }
        val platform = Regex("""<extensions\s+defaultExtensionNs="com\.intellij"\s*>(.*?)</extensions>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).map { it.range }.toList()
        handlers.filter { h -> platform.none { h.range.first in it } }.forEach { _ -> found += "an error handler sits outside <extensions defaultExtensionNs=\"com.intellij\">" }

        val reports = section(privacy, "Error reports")
        if (reports == null) {
            found += "PRIVACY.md has no '## Error reports' section"
        } else {
            val body = flat(reports)
            REQUIRED.filter { !body.contains(it) }.forEach { found += "the Error reports section doesn't state: $it" }
            if (Regex("""\bno (error|crash) reports\b""", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                found += "the Error reports section denies the reports it describes"
            }
        }

        // "The plugin sends no crash reports itself; the IDE can, as described under Error reports." is true: a sentence
        // that says no crash reports passes only when it points at the section.
        val text = flat(privacy)
        Regex("""\bno crash reports\b""", RegexOption.IGNORE_CASE).findAll(text).forEach { match ->
            // The sentence ends at its stop, or at the next heading when it has none.
            val end = Regex("""[.!?]|\s#""").find(text, match.range.last)?.range?.first ?: text.length
            if (!text.substring(match.range.first, end).contains("Error reports")) found += "PRIVACY.md still says no crash reports"
        }

        val network = section(privacy, "Network access")
        if (network == null) {
            found += "PRIVACY.md has no '## Network access' section"
        } else {
            val body = flat(network)
            if (!body.contains("None from the plugin")) found += "the Network access section doesn't say None from the plugin"
            if (!body.contains("Error reports")) found += "the Network access section doesn't point at Error reports"
        }

        if (privacy.any { it == Char(0x2014) || it == Char(0x2013) }) found += "PRIVACY.md has a long or short dash"
        return found
    }
}
