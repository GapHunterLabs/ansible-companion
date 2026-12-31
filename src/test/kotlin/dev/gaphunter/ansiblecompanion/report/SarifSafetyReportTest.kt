package dev.gaphunter.ansiblecompanion.report

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import junit.framework.TestCase

/**
 * The SARIF 2.1.0 report: one run, a rule for each check, a warning for each finding at the task's module key, with
 * paths relative to the project folder (`%SRCROOT%`) as URIs. The output parses as JSON whatever the messages and
 * paths hold, and never carries an absolute path.
 */
class SarifSafetyReportTest : TestCase() {
    private fun finding(path: String, line: Int, column: Int, kind: String, message: String) =
        ProjectFinding(path, line, column, kind, message)

    private val sample = SafetyReport(
        "2026.7.0",
        3,
        listOf(
            finding("roles/web/tasks/main.yml", 2, 3, "NO_LOG_PASSWORD", "Password message."),
            finding("site.yml", 4, 7, "VALIDATE_CERTS_DISABLED", "Certs message."),
            finding("site.yml", 4, 7, "RISKY_FILE_PERMISSIONS", "Mode message."),
        ),
        emptyList(),
    )

    private fun parse(report: SafetyReport): JsonObject = JsonParser.parseString(SarifSafetyReport.render(report)).asJsonObject

    private fun run(log: JsonObject) = log.getAsJsonArray("runs").single().asJsonObject

    fun `test the log is SARIF 2_1_0 with one run of Ansible Companion`() {
        val log = parse(sample)
        assertEquals("2.1.0", log.get("version").asString)
        assertEquals(SarifSafetyReport.SCHEMA, log.get("\$schema").asString)
        assertEquals(1, log.getAsJsonArray("runs").size())
        val driver = run(log).getAsJsonObject("tool").getAsJsonObject("driver")
        assertEquals("Ansible Companion", driver.get("name").asString)
        assertEquals("2026.7.0", driver.get("version").asString)
        assertEquals("https://github.com/GapHunterLabs/ansible-companion", driver.get("informationUri").asString)
        assertEquals("utf16CodeUnits", run(log).get("columnKind").asString)
    }

    fun `test there is a rule for each of the nine checks, in order, each a warning with its title`() {
        val rules = run(parse(sample)).getAsJsonObject("tool").getAsJsonObject("driver").getAsJsonArray("rules").map { it.asJsonObject }
        assertEquals(SafetyChecks.TITLES.keys.toList(), rules.map { it.get("id").asString })
        for (rule in rules) {
            val id = rule.get("id").asString
            assertEquals(id, SafetyChecks.TITLES.getValue(id), rule.getAsJsonObject("shortDescription").get("text").asString)
            assertEquals(id, "warning", rule.getAsJsonObject("defaultConfiguration").get("level").asString)
        }
    }

    fun `test each finding is a warning at its task, pointing at its rule`() {
        val run = run(parse(sample))
        val ids = run.getAsJsonObject("tool").getAsJsonObject("driver").getAsJsonArray("rules").map { it.asJsonObject.get("id").asString }
        val results = run.getAsJsonArray("results").map { it.asJsonObject }
        assertEquals(sample.findings.size, results.size)
        for ((finding, result) in sample.findings.zip(results)) {
            assertEquals(finding.kind, result.get("ruleId").asString)
            assertEquals("ruleIndex of ${finding.kind}", finding.kind, ids[result.get("ruleIndex").asInt])
            assertEquals("warning", result.get("level").asString)
            assertEquals(finding.message, result.getAsJsonObject("message").get("text").asString)
            val location = result.getAsJsonArray("locations").single().asJsonObject.getAsJsonObject("physicalLocation")
            val artifact = location.getAsJsonObject("artifactLocation")
            assertEquals(finding.path, artifact.get("uri").asString)
            assertEquals("%SRCROOT%", artifact.get("uriBaseId").asString)
            assertEquals(finding.line, location.getAsJsonObject("region").get("startLine").asInt)
            assertEquals(finding.column, location.getAsJsonObject("region").get("startColumn").asInt)
        }
    }

    fun `test a project with nothing to report still has an empty list of results`() {
        val run = run(parse(SafetyReport("2026.7.0", 2, emptyList(), emptyList())))
        assertEquals(0, run.getAsJsonArray("results").size())
        assertEquals(9, run.getAsJsonObject("tool").getAsJsonObject("driver").getAsJsonArray("rules").size())
    }

    fun `test any message comes back exactly as it was`() {
        val messages = listOf(
            "quote \" and backslash \\ and slash /",
            "new\nline, return\r, tab\t",
            "control " + 1.toChar() + " and " + 31.toChar() + " and delete " + 127.toChar(),
            "accent \u00e9, CJK \u4e2d, emoji " + String(Character.toChars(0x1F600)),
            "",
        )
        for (message in messages) {
            val report = SafetyReport("2026.7.0", 1, listOf(finding("a.yml", 1, 1, "RISKY_OCTAL", message)), emptyList())
            val result = run(parse(report)).getAsJsonArray("results").single().asJsonObject
            assertEquals(message, result.getAsJsonObject("message").get("text").asString)
        }
    }

    fun `test a path becomes a relative URI, with what a URI can't hold percent-encoded`() {
        assertEquals("roles/web/tasks/main.yml", SarifSafetyReport.uri("roles/web/tasks/main.yml"))
        assertEquals("roles/my%20role/tasks/main%20%231.yml", SarifSafetyReport.uri("roles/my role/tasks/main #1.yml"))
        assertEquals("a%3Ab/c.yml", SarifSafetyReport.uri("a:b/c.yml"))
        assertEquals("100%25/x%3Fy.yml", SarifSafetyReport.uri("100%/x?y.yml"))
        assertEquals("caf%C3%A9.yml", SarifSafetyReport.uri("caf\u00e9.yml"))
        assertEquals("keep-these_.~/A9.yaml", SarifSafetyReport.uri("keep-these_.~/A9.yaml"))
    }

    fun `test a check the report doesn't know yet gets its own rule`() {
        val report = SafetyReport("2026.7.0", 1, listOf(finding("a.yml", 1, 1, "SOMETHING_NEW", "New.")), emptyList())
        val run = run(parse(report))
        val ids = run.getAsJsonObject("tool").getAsJsonObject("driver").getAsJsonArray("rules").map { it.asJsonObject.get("id").asString }
        assertEquals(SafetyChecks.TITLES.keys.toList() + "SOMETHING_NEW", ids)
        assertEquals(9, run.getAsJsonArray("results").single().asJsonObject.get("ruleIndex").asInt)
    }

    fun `test the log names no absolute path and no local file`() {
        val text = SarifSafetyReport.render(sample)
        assertFalse(text, "file:" in text)
        assertFalse(text, "originalUriBaseIds" in text)
        assertTrue("ends with a newline", text.endsWith("}\n"))
    }
}
