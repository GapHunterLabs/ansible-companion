package dev.gaphunter.ansiblecompanion.report

/**
 * The report as a SARIF 2.1.0 log: one run, a rule for each check, and a warning for each finding at the module key of
 * its task. Paths are relative URIs under `%SRCROOT%`, the project folder, so the log names no absolute path and can be
 * committed or uploaded as it is. Columns count UTF-16 code units, which the run states.
 */
object SarifSafetyReport {
    const val SCHEMA = "https://json.schemastore.org/sarif-2.1.0.json"

    private const val INFORMATION_URI = "https://github.com/GapHunterLabs/ansible-companion"

    private const val HEX = "0123456789ABCDEF"

    fun render(report: SafetyReport): String {
        val kinds = SafetyChecks.kindsFor(report.findings)
        val ruleIndex = kinds.withIndex().associate { it.value to it.index }
        val rules = kinds.map { kind ->
            mapOf(
                "id" to kind,
                "shortDescription" to mapOf("text" to (SafetyChecks.TITLES[kind] ?: kind)),
                "defaultConfiguration" to mapOf("level" to "warning"),
            )
        }
        val results = report.findings.map { finding ->
            mapOf(
                "ruleId" to finding.kind,
                "ruleIndex" to ruleIndex.getValue(finding.kind),
                "level" to "warning",
                "message" to mapOf("text" to finding.message),
                "locations" to listOf(
                    mapOf(
                        "physicalLocation" to mapOf(
                            "artifactLocation" to mapOf("uri" to uri(finding.path), "uriBaseId" to "%SRCROOT%"),
                            "region" to mapOf("startLine" to finding.line, "startColumn" to finding.column),
                        ),
                    ),
                ),
            )
        }
        val driver = mapOf(
            "name" to "Ansible Companion",
            "version" to report.toolVersion,
            "informationUri" to INFORMATION_URI,
            "rules" to rules,
        )
        val run = linkedMapOf<String, Any>("tool" to mapOf("driver" to driver), "columnKind" to "utf16CodeUnits", "results" to results)
        // The findings the baseline accepted aren't results, so every tool leaves them out; the run says how many.
        report.baseline?.let {
            run["properties"] = mapOf("baselineFile" to SafetyBaseline.FILE_NAME, "acceptedFindings" to it.accepted, "goneFindings" to it.gone)
        }
        return Json.write(mapOf("\$schema" to SCHEMA, "version" to "2.1.0", "runs" to listOf(run))) + "\n"
    }

    /**
     * [path] as a relative URI reference: each UTF-8 byte outside the unreserved characters and `/` is percent-encoded,
     * so a space, `#`, `?`, `%` or a `:` in the first folder can't change what the URI means.
     */
    internal fun uri(path: String): String = buildString {
        for (byte in path.toByteArray(Charsets.UTF_8)) {
            val b = byte.toInt() and 0xFF
            val c = b.toChar()
            val unreserved = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' || c == '_' || c == '~'
            if (unreserved || c == '/') {
                append(c)
            } else {
                append('%').append(HEX[b shr 4]).append(HEX[b and 0xF])
            }
        }
    }
}

/** A JSON writer for maps, lists, strings and numbers, indented by two spaces, keys in the order given. */
internal object Json {
    fun write(value: Any?): String = StringBuilder().also { write(it, value, 0) }.toString()

    private fun write(out: StringBuilder, value: Any?, depth: Int) {
        when (value) {
            null -> out.append("null")
            is String -> string(out, value)
            is Int, is Long, is Boolean -> out.append(value.toString())
            is Map<*, *> -> container(out, value.entries.toList(), depth, '{', '}') { entry ->
                string(out, entry.key as String)
                out.append(": ")
                write(out, entry.value, depth + 1)
            }
            is List<*> -> container(out, value, depth, '[', ']') { write(out, it, depth + 1) }
            else -> throw IllegalArgumentException("no JSON form for ${value.javaClass.name}")
        }
    }

    private fun <T> container(out: StringBuilder, items: List<T>, depth: Int, open: Char, close: Char, item: (T) -> Unit) {
        if (items.isEmpty()) {
            out.append(open).append(close)
            return
        }
        out.append(open).append('\n')
        for ((i, element) in items.withIndex()) {
            indent(out, depth + 1)
            item(element)
            out.append(if (i < items.size - 1) ",\n" else "\n")
        }
        indent(out, depth)
        out.append(close)
    }

    private fun indent(out: StringBuilder, depth: Int) {
        repeat(depth) { out.append("  ") }
    }

    private fun string(out: StringBuilder, text: String) {
        out.append('"')
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c.code < 0x20 -> out.append("\\u").append(String.format("%04x", c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }
}
