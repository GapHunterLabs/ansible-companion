package dev.gaphunter.ansiblecompanion

import com.intellij.openapi.diagnostic.ErrorReportSubmitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            <description><![CDATA[
                <p>Everything runs inside the IDE. No telemetry and no network calls from the plugin itself. Error
                reports about this plugin go through the IDE to JetBrains Marketplace, also automatically where that is
                on (on by default in IntelliJ IDEA 2026.3.2).</p>
            ]]></description>
            <extensions defaultExtensionNs="com.intellij">
                <notificationGroup id="x" displayType="BALLOON"/>
                <errorHandler implementation="${PrivacyCheck.HANDLER}"/>
            </extensions>
        </idea-plugin>
    """.trimIndent()

    private val goodPrivacy = """
        # Privacy Policy: Ansible Companion

        ## What this plugin collects

        The plugin itself collects nothing. The plugin sends no crash reports itself; the IDE can, as described under Error reports.

        ## What it keeps on your machine

        A "Try Pro" notice shows once: the plugin keeps the plugin version that showed it in that project's own IDE settings.

        ## Error reports

        Ansible Companion registers the IDE's standard JetBrains Marketplace error
        reporter. The plugin itself sends nothing.

        - It is sent when you choose to send it from the IDE's error dialog. IDE
          versions with automatic error reporting also send it on their own; in
          IntelliJ IDEA 2026.3.2 that is on by default.
        - It carries the error message and stack trace, the IDE's update channel,
          the Java version, the operating system and CPU, the last IDE action you
          ran, an identifier of your IDE installation, the IDs of other plugins you
          installed, any attachment you tick in the dialog, which can hold the full
          text of a file you have open, and anything you write in the dialog.
        - When IntelliJ IDEA 2026.3.2 sends a report on its own, a stable build
          leaves attachments out, except those of a freeze; an EAP build doesn't.
        - It doesn't carry your JetBrains Account: the IDE adds the account's e-mail
          only when it is a @jetbrains.com address.
        - It is handled under JetBrains' privacy policy.

        ## Network access

        **None from the plugin.** A report, when it is sent, is sent by the IDE (see Error reports). Its stack
        trace can include file paths. An attachment of a report can also take the text of a file you have open off your machine.

        ## Third parties

        The plugin itself uses no third-party service. The IDE sends error reports to JetBrains Marketplace (see
        Error reports).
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
    fun `a section that says automatic reports wait for you to turn them on is caught`() {
        for (stale in listOf("if you have turned that on", "If you turned it on")) {
            val waiting = goodPrivacy.replace("in\n  IntelliJ IDEA 2026.3.2 that is on by default.", "in\n  IntelliJ IDEA 2026.3.2 that is on by default, $stale.")
            assertTrue(waiting != goodPrivacy)
            assertCaught("turn them on", problems(privacy = waiting))
        }
    }

    @Test
    fun `on by default without the version in its sentence is caught, also when the version is elsewhere`() {
        val vague = goodPrivacy
            .replace("in\n  IntelliJ IDEA 2026.3.2 that is on by default.", "in\n  recent IntelliJ IDEA versions that is on by default.")
            .replace("- It is handled under JetBrains' privacy policy.", "- It is handled under JetBrains' privacy policy. I checked 2026.3.2.")
        assertTrue(vague != goodPrivacy)
        val found = problems(privacy = vague)
        assertTrue("the version is still in the section, so only the sentence rule may catch it: $found", found.none { it.endsWith("doesn't state: 2026.3.2") })
        assertCaught("on by default without 2026.3.2", found)
    }

    @Test
    fun `a description with on by default but no version in that sentence is caught`() {
        val vague = goodXml.replace("(on by default in IntelliJ IDEA 2026.3.2)", "(on by default in recent IntelliJ IDEA). Checked on 2026.3.2")
        assertTrue(vague != goodXml)
        assertCaught("on by default without 2026.3.2", problems(xml = vague))
    }

    @Test
    fun `a policy that says automatic reporting is not on by default is caught`() {
        val negated = goodPrivacy.replace("that is on by default.", "that is not on by default.")
        assertTrue(negated != goodPrivacy)
        assertCaught("the Error reports section says automatic reporting is off by default", problems(privacy = negated))
    }

    @Test
    fun `a description that says automatic reporting is not on by default is caught`() {
        val negated = goodXml.replace("(on by default in IntelliJ IDEA 2026.3.2)", "(not on by default in IntelliJ IDEA 2026.3.2)")
        assertTrue(negated != goodXml)
        assertCaught("the description says automatic reporting is off by default", problems(xml = negated))
    }

    @Test
    fun `each way of turning the default around is counted, and the plain default is not`() {
        listOf("not on by default", "never on by default", "isn't on by default", "aren't on by default",
            "is no longer on by default", "off by default", "Not On By Default", "not\n  on by default").forEach {
            assertEquals(it, 1, PrivacyCheck.negatedDefaults("It is $it in 2026.3.2."))
        }
        listOf("on by default", "it's on by default", "turned on by default", "").forEach {
            assertEquals(it, 0, PrivacyCheck.negatedDefaults("It is $it in 2026.3.2."))
        }
    }

    @Test
    fun `a collects section that opens with a bare Nothing is caught, bold or plain`() {
        val line = "The plugin itself collects nothing. The plugin sends no crash reports itself"
        listOf("**Nothing.** The plugin itself", "Nothing. The plugin itself", "**nothing.** The plugin itself").forEach {
            val bare = goodPrivacy.replace(line, "$it collects nothing. The plugin sends no crash reports itself")
            assertTrue(it, bare != goodPrivacy)
            assertCaught("says a bare Nothing", problems(privacy = bare))
        }
    }

    @Test
    fun `a collects section that is missing, not limited to the plugin or not pointing at Error reports is caught`() {
        val noSection = goodPrivacy.replace("## What this plugin collects", "## What it gathers")
        assertCaught("no '## What this plugin collects' section", problems(privacy = noSection))
        val unlimited = goodPrivacy.replace("The plugin itself collects nothing.", "It collects nothing.")
        assertCaught("collects section doesn't limit itself to the plugin itself", problems(privacy = unlimited))
        val noPointer = goodPrivacy.replace("the IDE can, as described under Error reports.", "the IDE can.")
        assertTrue(noPointer != goodPrivacy)
        assertCaught("collects section doesn't point at Error reports", problems(privacy = noPointer))
    }

    @Test
    fun `a third parties section that says a bare None or doesn't name Marketplace is caught`() {
        val sentence = "The plugin itself uses no third-party service."
        listOf("None.", "**None.**", "none.").forEach {
            assertCaught("says a bare None", problems(privacy = goodPrivacy.replace(sentence, "$it $sentence")))
        }
        val noMarketplace = goodPrivacy.replace("The IDE sends error reports to JetBrains Marketplace (see\nError reports).", "")
        assertTrue(noMarketplace != goodPrivacy)
        assertCaught("doesn't name JetBrains Marketplace", problems(privacy = noMarketplace))
        val unlimited = goodPrivacy.replace(sentence, "It uses no third-party service.")
        assertCaught("Third parties section doesn't limit itself to the plugin itself", problems(privacy = unlimited))
        assertCaught("no '## Third parties' section", problems(privacy = goodPrivacy.substringBefore("## Third parties")))
    }

    @Test
    fun `a bare word is a sentence of its own, not a word inside one`() {
        assertTrue(PrivacyCheck.bareWord("Nothing.", "Nothing"))
        assertTrue(PrivacyCheck.bareWord("A. **Nothing.** B", "Nothing"))
        assertTrue(PrivacyCheck.bareWord("  x. nothing.", "Nothing"))
        assertFalse(PrivacyCheck.bareWord("x Nothing.", "Nothing"))
        assertFalse(PrivacyCheck.bareWord("Nothing is sent.", "Nothing"))
        assertFalse(PrivacyCheck.bareWord("It collects nothing at all.", "Nothing"))
        assertFalse(PrivacyCheck.bareWord("**The plugin itself collects and sends nothing.**", "Nothing"))
        assertFalse(PrivacyCheck.bareWord("None from the plugin.", "None"))
        assertFalse(PrivacyCheck.bareWord("NoneSuch.", "None"))
        assertFalse(PrivacyCheck.bareWord("", "None"))
    }

    @Test
    fun `a sentence runs past the dots of a version number`() {
        val text = "First one. It is on by default in 2026.3.2 until you turn it off. Last"
        assertEquals(" It is on by default in 2026.3.2 until you turn it off", PrivacyCheck.sentenceAround(text, text.indexOf("on by")))
        assertEquals("First one", PrivacyCheck.sentenceAround(text, 0))
        assertEquals(" Last", PrivacyCheck.sentenceAround(text, text.length - 1))
        assertEquals(0, PrivacyCheck.defaultsWithoutVersion(text))
        assertEquals(1, PrivacyCheck.defaultsWithoutVersion("On in 2026.3.2. It is on by default. "))
        assertEquals(0, PrivacyCheck.defaultsWithoutVersion(""))
    }

    @Test
    fun `a network section that says nothing is ever sent is caught`() {
        val never = goodPrivacy.replace("Its stack\ntrace can include file paths.", "Its stack\ntrace can include file paths. Nothing you write is ever sent anywhere.")
        assertTrue(never != goodPrivacy)
        assertCaught("ever sent anywhere", problems(privacy = never))
    }

    @Test
    fun `a network section that doesn't say a report can carry file paths is caught`() {
        val silent = goodPrivacy.replace("Its stack\ntrace can include file paths.", "")
        assertTrue(silent != goodPrivacy)
        assertCaught("file paths", problems(privacy = silent))
    }

    @Test
    fun `a network section that doesn't say an attachment can carry the text of a file is caught`() {
        val silent = goodPrivacy.replace(" An attachment of a report can also take the text of a file you have open off your machine.", "")
        assertTrue(silent != goodPrivacy)
        assertCaught("the Network access section doesn't say an attachment", problems(privacy = silent))
    }

    @Test
    fun `a policy that says nothing of the version the notice keeps is caught`() {
        val silent = goodPrivacy.replace("the plugin version that showed it", "a few values")
        assertTrue(silent != goodPrivacy)
        assertCaught("doesn't name the plugin version", problems(privacy = silent))
        assertCaught("no '## What it keeps on your machine' section", problems(privacy = goodPrivacy.replace("## What it keeps", "## What stays")))
    }

    @Test
    fun `a descriptor without a description is caught`() {
        assertCaught("no <description>", problems(xml = goodXml.replace(Regex("""\s*<description>.*?</description>""", RegexOption.DOT_MATCHES_ALL), "")))
    }

    @Test
    fun `a description that still says no network calls for everything is caught`() {
        val old = goodXml.replace("Everything runs inside the IDE. No telemetry and no network calls from the plugin itself.", "Everything runs inside the IDE: no network calls, no telemetry.")
        assertTrue(old != goodXml)
        assertCaught("no network calls", problems(xml = old))
    }

    @Test
    fun `each fact the description must state is required`() {
        for (phrase in PrivacyCheck.DESCRIPTION_REQUIRED) {
            val missing = goodXml.replace(Regex(phrase.split(" ").joinToString("""\s+""") { Regex.escape(it) }), "")
            assertTrue(missing != goodXml)
            assertCaught(phrase, problems(xml = missing))
        }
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
        "on their own",
        "stack trace",
        "operating system",
        "last IDE action",
        "identifier of your IDE installation",
        "JetBrains Account",
        "@jetbrains.com",
        "JetBrains' privacy policy",
        // IntelliJ IDEA 2026.3.2 ships automatic error reporting turned on (registry key ea.auto.report.allowed and
        // consent ea.auto.report both default to true), and a third-party plugin's errors take that path once it
        // registers this reporter.
        "on by default",
        "2026.3.2",
        // Fields the IDE adds besides the error: update.channel.status (2024.3 to 2026.3.2), os.cpu.arch (2025.2 and
        // 2026.3.2), os.cpu.count and plugins.nonbundled (2026.3.2).
        "update channel",
        "CPU",
        "plugins you installed",
        // The dialog sends the attachments that are ticked, and one can be the text of the open file. Sent on its own by
        // 2026.3.2, a report of a stable build has none but a freeze's; an EAP build keeps them.
        "any attachment you tick in the dialog",
        "the full text of a file you have open",
        "a stable build leaves attachments out, except those of a freeze; an EAP build doesn't",
    )

    /** Facts the plugin's Marketplace description states about the network and error reports. */
    val DESCRIPTION_REQUIRED = listOf(
        "from the plugin itself",
        "JetBrains Marketplace",
        "on by default",
        "2026.3.2",
    )

    private fun flat(text: String) = text.replace(Regex("""\s+"""), " ")

    /** Where a version was checked: the default is stated for IntelliJ IDEA 2026.3.2 only. */
    const val DEFAULT_VERSION = "2026.3.2"

    /**
     * The sentence of [text] around [index]. A sentence ends at a stop followed by a space or the end of the text, so
     * the dots inside a version number such as 2026.3.2 don't end it.
     */
    fun sentenceAround(text: String, index: Int): String {
        val stop = Regex("""[.!?](?=\s|$)""")
        val start = stop.findAll(text).map { it.range.last + 1 }.filter { it <= index }.lastOrNull() ?: 0
        val end = stop.find(text, index)?.range?.first ?: text.length
        return text.substring(start, end)
    }

    /**
     * The bytecode of 2026.3.2 has automatic reporting on by default, so a text that turns that around ("not on by
     * default", "off by default", "isn't on by default") is wrong however it names the version.
     */
    fun negatedDefaults(body: String): Int =
        Regex("""\b(?:not|never|isn't|aren't|is no longer)\s+on by default\b|\boff by default\b""", RegexOption.IGNORE_CASE)
            .findAll(body).count()

    /** Whether [body] has [word] as a whole sentence of its own ("Nothing.", "**None.**"), in any case. */
    fun bareWord(body: String, word: String): Boolean =
        Regex("""(?:^\s*|[.!?]\**\s+)\**${Regex.escape(word)}\.\**(?=\s|$)""", RegexOption.IGNORE_CASE).containsMatchIn(body)

    /** Every "on by default" in [body] has to name the version it was checked on, in the same sentence. */
    fun defaultsWithoutVersion(body: String): Int =
        Regex("""\bon by default\b""").findAll(body).count { !sentenceAround(body, it.range.first).contains(DEFAULT_VERSION) }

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

        val description = Regex("""<description>(.*?)</description>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)
        if (description == null) {
            found += "plugin.xml has no <description>"
        } else {
            val body = flat(description)
            DESCRIPTION_REQUIRED.filter { !body.contains(it) }.forEach { found += "the description doesn't state: $it" }
            if (defaultsWithoutVersion(body) > 0) found += "the description says on by default without $DEFAULT_VERSION in that sentence"
            if (negatedDefaults(body) > 0) found += "the description says automatic reporting is off by default"
            // "No network calls" is true only of the plugin: the sentence that says it has to say so.
            Regex("""\bno network calls\b""", RegexOption.IGNORE_CASE).findAll(body).forEach { match ->
                val end = Regex("""[.!?]""").find(body, match.range.last)?.range?.first ?: body.length
                if (!body.substring(match.range.first, end).contains("plugin itself")) {
                    found += "the description says no network calls without limiting it to the plugin itself"
                }
            }
        }

        val reports = section(privacy, "Error reports")
        if (reports == null) {
            found += "PRIVACY.md has no '## Error reports' section"
        } else {
            val body = flat(reports)
            REQUIRED.filter { !body.contains(it) }.forEach { found += "the Error reports section doesn't state: $it" }
            if (defaultsWithoutVersion(body) > 0) found += "the Error reports section says on by default without $DEFAULT_VERSION in that sentence"
            if (negatedDefaults(body) > 0) found += "the Error reports section says automatic reporting is off by default"
            if (Regex("""\bno (error|crash) reports\b""", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                found += "the Error reports section denies the reports it describes"
            }
            if (Regex("""\bif you (have )?turned (that|it) on\b""", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                found += "the Error reports section says automatic reports wait for you to turn them on"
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
            if (!body.contains("file paths")) found += "the Network access section doesn't say a report can carry file paths"
            if (!body.contains("An attachment of a report can also take the text of a file you have open off your machine")) {
                found += "the Network access section doesn't say an attachment can carry the text of a file"
            }
            if (Regex("""\bever sent anywhere\b""", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                found += "the Network access section says nothing is ever sent anywhere"
            }
        }

        val keeps = section(privacy, "What it keeps on your machine")
        if (keeps == null) {
            found += "PRIVACY.md has no '## What it keeps on your machine' section"
        } else if (!flat(keeps).contains("the plugin version that showed it in that project's own IDE settings")) {
            found += "the What it keeps on your machine section doesn't name the plugin version the Try Pro notice keeps"
        }

        // A bare "Nothing." or "None." is false once the plugin registers an error reporter: the IDE sends its reports to
        // JetBrains Marketplace. Each section has to say the plugin itself, and point at where the reports go.
        val collects = section(privacy, "What this plugin collects")
        if (collects == null) {
            found += "PRIVACY.md has no '## What this plugin collects' section"
        } else {
            val body = flat(collects)
            if (bareWord(body, "Nothing")) found += "the What this plugin collects section says a bare Nothing"
            if (!body.contains("plugin itself")) found += "the What this plugin collects section doesn't limit itself to the plugin itself"
            if (!body.contains("Error reports")) found += "the What this plugin collects section doesn't point at Error reports"
        }
        val parties = section(privacy, "Third parties")
        if (parties == null) {
            found += "PRIVACY.md has no '## Third parties' section"
        } else {
            val body = flat(parties)
            if (bareWord(body, "None")) found += "the Third parties section says a bare None"
            if (!body.contains("plugin itself")) found += "the Third parties section doesn't limit itself to the plugin itself"
            if (!body.contains("JetBrains Marketplace")) found += "the Third parties section doesn't name JetBrains Marketplace"
        }

        if (privacy.any { it == Char(0x2014) || it == Char(0x2013) }) found += "PRIVACY.md has a long or short dash"
        return found
    }
}
