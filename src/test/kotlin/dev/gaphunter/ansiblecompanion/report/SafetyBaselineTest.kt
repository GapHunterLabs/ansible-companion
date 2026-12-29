package dev.gaphunter.ansiblecompanion.report

import junit.framework.TestCase

/**
 * The baseline file: written in a stable order, read back to the same entries, and rejected with a message that names
 * the member at fault (never a value it holds) when it is malformed, of another version or too big. Matching leaves out
 * one finding per accepted entry, by path, check, module and task name, whatever line the finding moved to.
 */
class SafetyBaselineTest : TestCase() {
    private val apt = ProjectFinding("roles/web/tasks/main.yml", 6, 3, "PACKAGE_LATEST", "apt message", "ansible.builtin.apt", "upgrade nginx")
    private val getUrl = ProjectFinding("playbook.yml", 4, 7, "VALIDATE_CERTS_DISABLED", "get_url message", "ansible.builtin.get_url", "fetch")
    private val user = ProjectFinding("roles/web/tasks/main.yml", 2, 3, "NO_LOG_PASSWORD", "user message", "ansible.builtin.user", "set the password")

    private fun entryJson(path: String = "a.yml", check: String = "RISKY_OCTAL", module: String = "file", task: String = "t") =
        "{\"path\":\"$path\",\"check\":\"$check\",\"module\":\"$module\",\"task\":\"$task\"}"

    private fun parse(text: String) = SafetyBaseline.parse(text.toByteArray(Charsets.UTF_8))

    private fun rejected(bytes: ByteArray): String {
        try {
            SafetyBaseline.parse(bytes)
        } catch (e: InvalidBaselineException) {
            val message = e.message.orEmpty()
            assertTrue(message, message.startsWith(".gaphunter-ansible-baseline.json "))
            return message
        }
        fail("accepted: " + String(bytes, Charsets.UTF_8).take(80))
        error("unreachable")
    }

    private fun rejected(text: String) = rejected(text.toByteArray(Charsets.UTF_8))

    private fun assertRejected(text: String, part: String) {
        val message = rejected(text)
        assertTrue("'$part' not in: $message", part in message)
    }

    fun `test the file is written sorted by path, check, module and task, two spaces, one newline at the end`() {
        val expected = "{\n" +
            "  \"version\": 1,\n" +
            "  \"findings\": [\n" +
            "    {\n" +
            "      \"path\": \"playbook.yml\",\n" +
            "      \"check\": \"VALIDATE_CERTS_DISABLED\",\n" +
            "      \"module\": \"ansible.builtin.get_url\",\n" +
            "      \"task\": \"fetch\"\n" +
            "    },\n" +
            "    {\n" +
            "      \"path\": \"roles/web/tasks/main.yml\",\n" +
            "      \"check\": \"NO_LOG_PASSWORD\",\n" +
            "      \"module\": \"ansible.builtin.user\",\n" +
            "      \"task\": \"set the password\"\n" +
            "    },\n" +
            "    {\n" +
            "      \"path\": \"roles/web/tasks/main.yml\",\n" +
            "      \"check\": \"PACKAGE_LATEST\",\n" +
            "      \"module\": \"ansible.builtin.apt\",\n" +
            "      \"task\": \"upgrade nginx\"\n" +
            "    }\n" +
            "  ]\n" +
            "}\n"
        assertEquals(expected, SafetyBaseline.render(listOf(apt, getUrl, user)))
    }

    fun `test the file stores no line, column or message`() {
        val text = SafetyBaseline.render(listOf(apt))
        for (absent in listOf("line", "column", "message", "apt message")) assertFalse(absent, absent in text)
    }

    fun `test no findings give an empty list`() {
        assertEquals("{\n  \"version\": 1,\n  \"findings\": []\n}\n", SafetyBaseline.render(emptyList()))
        assertEquals(emptyList<BaselineEntry>(), parse(SafetyBaseline.render(emptyList())))
    }

    fun `test what is written reads back to the same entries, duplicates and odd task names too`() {
        val eAcute = 0xE9.toChar()
        val emoji = String(Character.toChars(0x1F680))
        val odd = listOf(
            user.copy(task = "say \"hi\" \\ back\nslash\ttab"),
            user.copy(task = ""),
            user.copy(path = "roles/caf$eAcute/tasks/main.yml", task = "deploy $emoji"),
            user.copy(task = "control " + 1.toChar() + 31.toChar()),
            apt,
            apt,
        )
        val read = parse(SafetyBaseline.render(odd))
        assertEquals(odd.map(SafetyBaseline::entryOf).sortedWith(compareBy({ it.path }, { it.check }, { it.module }, { it.task })), read)
        assertEquals("both copies of a duplicate are kept", 2, read.count { it == SafetyBaseline.entryOf(apt) })
    }

    fun `test control characters are written as JSON escapes, never raw`() {
        // A reader may take raw control characters, so the round trip above can't tell; this checks what is written.
        val escape = "\\" + "u"
        val text = SafetyBaseline.render(listOf(user.copy(task = "a" + 1.toChar() + "b" + 31.toChar() + "c" + 0.toChar())))
        assertTrue(text, "\"task\": \"a${escape}0001b${escape}001fc${escape}0000\"" in text)
        assertEquals("only the line breaks of the layout", text.count { it == '\n' }, text.count { it < ' ' })
    }

    fun `test a byte order mark at the start is accepted`() {
        val text = 0xFEFF.toChar() + "{\"version\":1,\"findings\":[${entryJson()}]}"
        assertEquals(listOf(BaselineEntry("a.yml", "RISKY_OCTAL", "file", "t")), parse(text))
    }

    fun `test an empty or blank file is rejected`() {
        assertRejected("", "is empty")
        assertRejected("  \n ", "is empty")
    }

    fun `test text that isn't strict JSON is rejected`() {
        assertRejected("{", "isn't valid JSON")
        assertRejected("{version:1,findings:[]}", "isn't valid JSON")
        assertRejected("{'version':1,'findings':[]}", "isn't valid JSON")
        assertRejected("{\"version\":1,\"findings\":[]} {}", "isn't valid JSON")
        assertRejected("{\"version\":1,\"findings\":[]} // note", "isn't valid JSON")
    }

    fun `test the top level must be an object with version 1 and a list of findings`() {
        assertRejected("[]", "must be a JSON object")
        assertRejected("\"text\"", "must be a JSON object")
        assertRejected("{\"findings\":[]}", "version is missing")
        assertRejected("{\"version\":\"1\",\"findings\":[]}", "version must be a number")
        assertRejected("{\"version\":2,\"findings\":[]}", "version 2 isn't supported")
        assertRejected("{\"version\":1.0,\"findings\":[]}", "isn't supported")
        assertRejected("{\"version\":0,\"findings\":[]}", "version 0 isn't supported")
        assertRejected("{\"version\":1}", "findings is missing")
        assertRejected("{\"version\":1,\"findings\":{}}", "findings must be a list")
        assertRejected("{\"version\":1,\"findings\":null}", "findings must be a list")
        assertRejected("{\"version\":1,\"version\":1,\"findings\":[]}", "version appears twice")
        assertRejected("{\"version\":1,\"findings\":[],\"extra\":true}", "unknown member \"extra\"")
    }

    fun `test each entry needs its four members as non-empty strings, task may be empty`() {
        fun list(vararg entries: String) = "{\"version\":1,\"findings\":[${entries.joinToString(",")}]}"
        assertRejected(list("1"), "findings[0] must be an object")
        assertRejected(list(entryJson(), "[]"), "findings[1] must be an object")
        assertRejected(list("{\"path\":\"a.yml\",\"module\":\"file\",\"task\":\"t\"}"), "findings[0].check is missing")
        assertRejected(list("{\"check\":\"X\",\"module\":\"file\",\"task\":\"t\"}"), "findings[0].path is missing")
        assertRejected(list("{\"path\":\"a.yml\",\"check\":\"X\",\"task\":\"t\"}"), "findings[0].module is missing")
        assertRejected(list("{\"path\":\"a.yml\",\"check\":\"X\",\"module\":\"file\"}"), "findings[0].task is missing")
        assertRejected(list("{\"path\":\"a.yml\",\"check\":5,\"module\":\"file\",\"task\":\"t\"}"), "findings[0].check must be a string")
        assertRejected(list("{\"path\":\"a.yml\",\"check\":\"X\",\"module\":\"file\",\"task\":null}"), "findings[0].task must be a string")
        assertRejected(list("{\"path\":[],\"check\":\"X\",\"module\":\"file\",\"task\":\"t\"}"), "findings[0].path must be a string")
        assertRejected(list(entryJson(path = "")), "findings[0].path is empty")
        assertRejected(list(entryJson(check = "")), "findings[0].check is empty")
        assertRejected(list(entryJson(module = "")), "findings[0].module is empty")
        assertRejected(list("{\"path\":\"a\",\"path\":\"b\",\"check\":\"X\",\"module\":\"file\",\"task\":\"t\"}"), "findings[0].path appears twice")
        assertRejected(list(entryJson().dropLast(1) + ",\"chek\":\"X\"}"), "findings[0] has an unknown member \"chek\"")
        assertEquals(listOf(BaselineEntry("a.yml", "X", "file", "")), parse(list(entryJson(check = "X", task = ""))))
    }

    fun `test the message never repeats a value from the file`() {
        val message = rejected("{\"version\":1,\"findings\":[{\"path\":\"hunter2-secret\",\"check\":7,\"module\":\"m\",\"task\":\"t\"}]}")
        assertFalse(message, "hunter2" in message)
        val versionMessage = rejected("{\"version\":\"hunter2\",\"findings\":[]}")
        assertFalse(versionMessage, "hunter2" in versionMessage)
    }

    fun `test bytes that aren't UTF-8 are rejected`() {
        val bytes = "{\"version\":1,\"findings\":[{\"path\":\"".toByteArray() + byteArrayOf(0xC3.toByte(), 0x28) +
            "\",\"check\":\"X\",\"module\":\"m\",\"task\":\"t\"}]}".toByteArray()
        assertTrue(rejected(bytes), "isn't UTF-8" in rejected(bytes))
    }

    fun `test a file of exactly the size limit is read and one byte more is rejected`() {
        val json = "{\"version\":1,\"findings\":[${entryJson()}]}"
        val atLimit = json + " ".repeat(SafetyBaseline.MAX_BYTES - json.length)
        assertEquals(SafetyBaseline.MAX_BYTES, atLimit.toByteArray().size)
        assertEquals(1, parse(atLimit).size)
        assertTrue("is over 8 MB" in rejected("$atLimit "))
    }

    fun `test matching ignores the line, the column and the message`() {
        val moved = user.copy(line = 40, column = 9, message = "reworded")
        val report = SafetyReport("v", 1, listOf(moved, apt), 0)
        val applied = SafetyBaseline.apply(report, listOf(SafetyBaseline.entryOf(user)))
        assertEquals(listOf(apt), applied.findings)
        assertEquals(BaselineSummary(accepted = 1, gone = 0), applied.baseline)
    }

    fun `test each accepted entry leaves out one finding, and entries left over count as gone`() {
        val twice = SafetyReport("v", 1, listOf(apt, apt.copy(line = 9)), 0)
        val one = SafetyBaseline.apply(twice, listOf(SafetyBaseline.entryOf(apt)))
        assertEquals(listOf(apt.copy(line = 9)), one.findings)
        assertEquals(BaselineSummary(1, 0), one.baseline)

        val once = SafetyReport("v", 1, listOf(apt), 0)
        val extra = SafetyBaseline.apply(once, List(3) { SafetyBaseline.entryOf(apt) })
        assertEquals(emptyList<ProjectFinding>(), extra.findings)
        assertEquals(BaselineSummary(1, 2), extra.baseline)
    }

    fun `test a different path, check, module or task name, or a path in another case, is not the same finding`() {
        val entry = SafetyBaseline.entryOf(user)
        for (other in listOf(
            entry.copy(path = "roles/web/tasks/other.yml"),
            entry.copy(path = "Roles/web/tasks/main.yml"),
            entry.copy(check = "PACKAGE_LATEST"),
            entry.copy(module = "user"),
            entry.copy(task = "set the password "),
        )) {
            val applied = SafetyBaseline.apply(SafetyReport("v", 1, listOf(user), 0), listOf(other))
            assertEquals("$other", listOf(user), applied.findings)
            assertEquals("$other", BaselineSummary(0, 1), applied.baseline)
        }
    }

    fun `test an empty baseline keeps every finding and the rest of the report`() {
        val report = SafetyReport("2026.7.0", 3, listOf(user, apt), 2)
        val applied = SafetyBaseline.apply(report, emptyList())
        assertEquals(report.copy(baseline = BaselineSummary(0, 0)), applied)
    }
}
