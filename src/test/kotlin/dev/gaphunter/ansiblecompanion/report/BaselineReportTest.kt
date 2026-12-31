package dev.gaphunter.ansiblecompanion.report

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import junit.framework.TestCase
import java.nio.file.Path

/**
 * With a baseline file the report lists only new findings and says how many the baseline accepted and how many accepted
 * findings are gone; without one, it reads as before. The notification says the same in one line.
 */
class BaselineReportTest : TestCase() {
    private val octal = ProjectFinding("site.yml", 3, 5, "RISKY_OCTAL", "Mode 644 looks octal", "ansible.builtin.file", "set mode")
    private val latest = ProjectFinding("site.yml", 9, 5, "PACKAGE_LATEST", "state: latest", "ansible.builtin.apt", "upgrade")

    private fun report(files: Int, findings: List<ProjectFinding>, baseline: BaselineSummary?, notYaml: List<String> = emptyList()) =
        SafetyReport("2026.7.0", files, findings, notYaml, baseline)

    private fun markdownHead(report: SafetyReport) = MarkdownSafetyReport.render(report).substringBefore("| Check | Findings |")

    fun `test the Markdown report says what the baseline accepted and what is gone`() {
        assertEquals(
            "# Ansible safety report\n\n" +
                "Ansible Companion 2026.7.0 checked 2 Ansible files and found 1 new finding in 1 of them.\n\n" +
                "2 findings accepted in the baseline (`.gaphunter-ansible-baseline.json`) aren't listed. " +
                "1 accepted finding is no longer in the project; save the baseline again to drop it.\n\n",
            markdownHead(report(2, listOf(octal), BaselineSummary(accepted = 2, gone = 1))),
        )
    }

    fun `test singular and plural forms, and nothing new`() {
        assertEquals(
            "# Ansible safety report\n\n" +
                "Ansible Companion 2026.7.0 checked 1 Ansible file and found nothing new to report.\n\n" +
                "1 finding accepted in the baseline (`.gaphunter-ansible-baseline.json`) isn't listed.\n\n",
            markdownHead(report(1, emptyList(), BaselineSummary(1, 0))),
        )
        assertEquals(
            "# Ansible safety report\n\n" +
                "Ansible Companion 2026.7.0 checked 1 Ansible file and found 2 new findings in it.\n\n" +
                "2 accepted findings are no longer in the project; save the baseline again to drop them.\n\n",
            markdownHead(report(1, listOf(octal, latest), BaselineSummary(0, 2))),
        )
    }

    fun `test an empty project with a baseline says the accepted findings are gone`() {
        assertEquals(
            "# Ansible safety report\n\n" +
                "Ansible Companion 2026.7.0 found no Ansible files to check.\n\n" +
                "1 accepted finding is no longer in the project; save the baseline again to drop it.\n\n",
            markdownHead(report(0, emptyList(), BaselineSummary(0, 1))),
        )
    }

    fun `test a baseline that changed nothing adds no note but still says new`() {
        assertEquals(
            "# Ansible safety report\n\n" +
                "Ansible Companion 2026.7.0 checked 2 Ansible files and found 2 new findings in 1 of them.\n\n",
            markdownHead(report(2, listOf(octal, latest), BaselineSummary(0, 0))),
        )
    }

    fun `test the baseline note comes after the note on files not read as YAML`() {
        val head = markdownHead(report(2, listOf(octal), BaselineSummary(1, 0), notYaml = listOf("huge.yml")))
        val yamlNote = head.indexOf("1 YAML file wasn't checked")
        val baselineNote = head.indexOf("1 finding accepted in the baseline")
        assertTrue(head, yamlNote > 0 && baselineNote > yamlNote)
    }

    fun `test without a baseline the Markdown report has no baseline wording`() {
        val text = MarkdownSafetyReport.render(report(2, listOf(octal), null))
        for (absent in listOf("new finding", "baseline", "accepted")) assertFalse(absent, absent in text)
        assertTrue(text, "found 1 finding in 1 of them." in text)
    }

    fun `test only the listed findings are in the tables`() {
        val text = MarkdownSafetyReport.render(report(1, listOf(octal), BaselineSummary(3, 0)))
        assertTrue(text, "| 3 | `RISKY_OCTAL` |" in text)
        assertTrue(text, "| Shell pipeline without pipefail (`RISKY_SHELL_PIPE`) | 0 |" in text)
    }

    private fun sarifRun(report: SafetyReport): JsonObject =
        JsonParser.parseString(SarifSafetyReport.render(report)).asJsonObject.getAsJsonArray("runs")[0].asJsonObject

    fun `test the SARIF log names the baseline and its counts in the run's properties`() {
        val run = sarifRun(report(2, listOf(octal), BaselineSummary(2, 1)))
        val properties = run.getAsJsonObject("properties")
        assertEquals(".gaphunter-ansible-baseline.json", properties.get("baselineFile").asString)
        assertEquals(2, properties.get("acceptedFindings").asInt)
        assertEquals(1, properties.get("goneFindings").asInt)
        assertEquals(3, properties.size())
        assertEquals(1, run.getAsJsonArray("results").size())
    }

    fun `test without a baseline the SARIF run has no properties`() {
        assertFalse(sarifRun(report(1, listOf(octal), null)).has("properties"))
    }

    private val destination: Path = Path.of("out", "r.md")

    fun `test the notification counts new findings and what the baseline accepted`() {
        assertEquals(
            "Ansible safety report written to r.md: 1 new finding in 1 of 2 Ansible files (2 accepted in the baseline).",
            ReportExport.writtenMessage(report(2, listOf(octal), BaselineSummary(2, 0)), destination),
        )
        assertEquals(
            "Ansible safety report written to r.md: nothing new to report in 2 Ansible files (1 accepted in the baseline).",
            ReportExport.writtenMessage(report(2, emptyList(), BaselineSummary(1, 0)), destination),
        )
        assertEquals(
            "Ansible safety report written to r.md: 2 new findings in 1 Ansible file.",
            ReportExport.writtenMessage(report(1, listOf(octal, latest), BaselineSummary(0, 3)), destination),
        )
        assertEquals(
            "Ansible safety report written to r.md: no Ansible files under the project folder.",
            ReportExport.writtenMessage(report(0, emptyList(), BaselineSummary(0, 1)), destination),
        )
    }

    fun `test without a baseline the notification is unchanged`() {
        assertEquals(
            "Ansible safety report written to r.md: 1 finding in 1 of 2 Ansible files.",
            ReportExport.writtenMessage(report(2, listOf(octal), null), destination),
        )
    }

    fun `test notification text can't add markup`() {
        assertEquals("&lt;b&gt;x&lt;/b&gt; &amp; y", ReportExport.htmlSafe("<b>x</b> & y"))
        assertEquals("plain text, no markup", ReportExport.htmlSafe("plain text, no markup"))
    }
}
