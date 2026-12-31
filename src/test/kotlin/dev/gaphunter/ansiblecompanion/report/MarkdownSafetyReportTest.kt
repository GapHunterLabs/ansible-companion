package dev.gaphunter.ansiblecompanion.report

import junit.framework.TestCase

/**
 * The Markdown report: one sentence, a table with every check and its count, then one table per file. Text that comes
 * from the project (paths, and the module or file names a message quotes) can't add formatting, links, HTML or table
 * cells.
 */
class MarkdownSafetyReportTest : TestCase() {
    private fun finding(path: String, line: Int, kind: String, message: String) = ProjectFinding(path, line, 3, kind, message)

    private fun summaryTable(counts: Map<String, Int>) = buildString {
        append("| Check | Findings |\n| --- | ---: |\n")
        for ((kind, title) in SafetyChecks.TITLES) append("| $title (`$kind`) | ${counts[kind] ?: 0} |\n")
    }

    fun `test a report lists each file's findings under a summary of every check`() {
        val report = SafetyReport(
            "2026.7.0",
            3,
            listOf(
                finding("roles/web/tasks/main.yml", 2, "NO_LOG_PASSWORD", "Password message."),
                finding("roles/web/tasks/main.yml", 6, "PACKAGE_LATEST", "Latest message."),
                finding("site.yml", 4, "VALIDATE_CERTS_DISABLED", "Certs message."),
            ),
            emptyList(),
        )
        val expected = "# Ansible safety report\n\n" +
            "Ansible Companion 2026.7.0 checked 3 Ansible files and found 3 findings in 2 of them.\n\n" +
            summaryTable(mapOf("NO_LOG_PASSWORD" to 1, "PACKAGE_LATEST" to 1, "VALIDATE_CERTS_DISABLED" to 1)) +
            "\n## roles/web/tasks/main.yml\n\n" +
            "| Line | Check | Finding |\n| ---: | --- | --- |\n" +
            "| 2 | `NO_LOG_PASSWORD` | Password message. |\n" +
            "| 6 | `PACKAGE_LATEST` | Latest message. |\n" +
            "\n## site.yml\n\n" +
            "| Line | Check | Finding |\n| ---: | --- | --- |\n" +
            "| 4 | `VALIDATE_CERTS_DISABLED` | Certs message. |\n"
        assertEquals(expected, MarkdownSafetyReport.render(report))
    }

    fun `test the summary names the nine checks in the order the editor runs them`() {
        assertEquals(
            listOf(
                "NO_LOG_PASSWORD", "NO_LOG_VAULT_INCLUDE", "VALIDATE_CERTS_DISABLED", "RISKY_FILE_PERMISSIONS",
                "RISKY_OCTAL", "RISKY_SHELL_PIPE", "PACKAGE_LATEST", "LATEST_VERSION", "AVOID_IMPLICIT_COPY_CONTENT",
            ),
            SafetyChecks.TITLES.keys.toList(),
        )
        assertTrue("every check has a title", SafetyChecks.TITLES.values.all { it.isNotBlank() })
    }

    fun `test nothing to report still shows what was checked`() {
        val expected = "# Ansible safety report\n\n" +
            "Ansible Companion 2026.7.0 checked 2 Ansible files and found nothing to report.\n\n" +
            summaryTable(emptyMap())
        assertEquals(expected, MarkdownSafetyReport.render(SafetyReport("2026.7.0", 2, emptyList(), emptyList())))
    }

    fun `test a project without Ansible files says so`() {
        val expected = "# Ansible safety report\n\n" +
            "Ansible Companion 2026.7.0 found no Ansible files to check.\n\n" +
            summaryTable(emptyMap())
        assertEquals(expected, MarkdownSafetyReport.render(SafetyReport("2026.7.0", 0, emptyList(), emptyList())))
    }

    fun `test one file and one finding read in the singular`() {
        val text = MarkdownSafetyReport.render(
            SafetyReport("2026.7.0", 1, listOf(finding("site.yml", 4, "RISKY_OCTAL", "Octal.")), emptyList()),
        )
        assertTrue(text, "Ansible Companion 2026.7.0 checked 1 Ansible file and found 1 finding in it.\n" in text)
    }

    fun `test files the IDE doesn't read as YAML are named after the sentence`() {
        val one = MarkdownSafetyReport.render(SafetyReport("2026.7.0", 2, emptyList(), listOf("a.yml")))
        assertTrue(
            one,
            "found nothing to report.\n\n1 YAML file wasn't checked because the IDE doesn't read it as YAML " +
                "(a file over its size limit is one reason):\n\n- `a.yml`\n\n| Check |" in one,
        )
        val odd = listOf("b/1. x|y.yml", "c/`d`\n`e``f.yml")
        val two = MarkdownSafetyReport.render(SafetyReport("2026.7.0", 2, emptyList(), odd))
        assertTrue(
            two,
            "\n\n2 YAML files weren't checked because the IDE doesn't read them as YAML (a file over its size limit is one reason):\n\n" +
                "- `b/1. x|y.yml`\n- ```c/`d` `e``f.yml```\n\n| Check |" in two,
        )
        assertEquals("a backtick at either end needs a space", "`` `a` ``", MarkdownSafetyReport.codeSpan("`a`"))
        val none = MarkdownSafetyReport.render(SafetyReport("2026.7.0", 2, emptyList(), emptyList()))
        assertFalse(none, "wasn't checked" in none || "weren't checked" in none)
    }

    fun `test text from the project can't add formatting, links, HTML or table cells`() {
        val path = "roles/a|b*c/tasks/x_y_.yml"
        val message = "Line one\nline | two <b>bold</b> `code` [link](u) ~~s~~ \$x\$ &amp; #h _e_ snake_case \\back"
        val text = MarkdownSafetyReport.render(SafetyReport("2026.7.0", 1, listOf(finding(path, 7, "RISKY_SHELL_PIPE", message)), emptyList()))

        assertTrue(text, "\n## roles/a\\|b\\*c/tasks/x_y\\_.yml\n" in text)
        val row = "| 7 | `RISKY_SHELL_PIPE` | Line one line \\| two \\<b\\>bold\\</b\\> \\`code\\` \\[link\\](u) " +
            "\\~\\~s\\~\\~ \\\$x\\\$ \\&amp; \\#h \\_e\\_ snake_case \\\\back |\n"
        assertTrue(text, row in text)
        for (line in text.lines().filter { it.startsWith("|") }) {
            val cells = Regex("""(?<!\\)\|""").findAll(line).count()
            assertTrue("a row with an extra cell: $line", cells == 3 || cells == 4)
        }
    }

    fun `test a check the report doesn't know yet still gets its row and its findings`() {
        val text = MarkdownSafetyReport.render(
            SafetyReport("2026.7.0", 1, listOf(finding("site.yml", 1, "SOMETHING_NEW", "New.")), emptyList()),
        )
        assertTrue(text, "| `AVOID_IMPLICIT_COPY_CONTENT` |" !in text)
        assertTrue(text, "| copy content that is a dict or a list (`AVOID_IMPLICIT_COPY_CONTENT`) | 0 |\n| `SOMETHING_NEW` | 1 |\n" in text)
        assertTrue(text, "| 1 | `SOMETHING_NEW` | New. |\n" in text)
    }
}
