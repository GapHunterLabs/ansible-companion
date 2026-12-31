package dev.gaphunter.ansiblecompanion.report

/**
 * The report as Markdown: one sentence, a table with every check and its count, then one table per file with the line,
 * the check and the message of each finding.
 *
 * Paths, and the module or file names a message quotes, come from the project. They are escaped so they can't add
 * formatting, a link, HTML or a table cell; a line break becomes a space. A word GitHub would turn into a link by
 * itself (`www.example.com`, `https://...`, an e-mail address, `owner/repo#1`) goes in a code span: a backslash doesn't
 * stop that when GitHub shows a file of a repository.
 */
object MarkdownSafetyReport {
    private const val ALWAYS_ESCAPED = "\\`*[]<>|~\$&#"

    private val CHECK_ID = Regex("[A-Z0-9_]+")

    /** What a code span can hold as it is: no space, no quote around a name, no backtick and no table cell border. */
    private val WORD = Regex("""[^\s'"`|]+""")

    private val LINKED_BY_ITSELF = Regex("""://|www\.|@|#\d""", RegexOption.IGNORE_CASE)

    fun render(report: SafetyReport): String = buildString {
        append("# Ansible safety report\n\n")
        append(summary(report)).append("\n")
        if (report.filesNotReadAsYaml.isNotEmpty()) {
            append("\n").append(notReadAsYaml(report.filesNotReadAsYaml.size)).append("\n\n")
            for (path in report.filesNotReadAsYaml) append("- ").append(codeSpan(path)).append("\n")
        }
        val baselineNote = report.baseline?.let(::baselineNote).orEmpty()
        if (baselineNote.isNotEmpty()) append("\n").append(baselineNote).append("\n")
        append("\n| Check | Findings |\n| --- | ---: |\n")
        val counts = report.findings.groupingBy { it.kind }.eachCount()
        for (kind in SafetyChecks.kindsFor(report.findings)) {
            val title = SafetyChecks.TITLES[kind]
            val name = if (title != null) "$title (${check(kind)})" else check(kind)
            append("| ").append(name).append(" | ").append(counts[kind] ?: 0).append(" |\n")
        }
        for ((path, findings) in report.findings.groupBy { it.path }) {
            append("\n## ").append(escape(path)).append("\n\n")
            append("| Line | Check | Finding |\n| ---: | --- | --- |\n")
            for (finding in findings) {
                append("| ").append(finding.line).append(" | ").append(check(finding.kind)).append(" | ")
                    .append(escape(finding.message)).append(" |\n")
            }
        }
    }

    private fun summary(report: SafetyReport): String {
        val tool = "Ansible Companion ${escape(report.toolVersion)}"
        val files = report.filesChecked
        if (files == 0) return "$tool found no Ansible files to check."
        val checked = "$tool checked ${count(files, "Ansible file", "Ansible files")}"
        val found = report.findings.size
        val new = if (report.baseline == null) "" else "new "
        if (found == 0) return "$checked and found nothing ${new}to report."
        val where = if (files == 1) "in it" else "in ${report.findings.map { it.path }.distinct().size} of them"
        return "$checked and found ${count(found, "${new}finding", "${new}findings")} $where."
    }

    private fun baselineNote(baseline: BaselineSummary): String {
        val file = "(`${SafetyBaseline.FILE_NAME}`)"
        val accepted = when (baseline.accepted) {
            0 -> null
            1 -> "1 finding accepted in the baseline $file isn't listed."
            else -> "${baseline.accepted} findings accepted in the baseline $file aren't listed."
        }
        val gone = when (baseline.gone) {
            0 -> null
            1 -> "1 accepted finding is no longer in the project; save the baseline again to drop it."
            else -> "${baseline.gone} accepted findings are no longer in the project; save the baseline again to drop them."
        }
        return listOfNotNull(accepted, gone).joinToString(" ")
    }

    private fun notReadAsYaml(files: Int): String =
        if (files == 1) {
            "1 YAML file wasn't checked because the IDE doesn't read it as YAML (a file over its size limit is one reason):"
        } else {
            "$files YAML files weren't checked because the IDE doesn't read them as YAML (a file over its size limit is one reason):"
        }

    private fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

    private fun check(kind: String) = if (CHECK_ID.matches(kind)) "`$kind`" else escape(kind)

    /**
     * Backslash-escapes every character that can start formatting, a link, HTML, an entity, math or a cell. An
     * underscore between two letters or digits (`no_log`) can't start emphasis, so it stays as it is. A word that would
     * become a link by itself goes in a code span, where nothing needs escaping.
     */
    internal fun escape(text: String): String = buildString {
        val linked = WORD.findAll(text).filter { LINKED_BY_ITSELF.containsMatchIn(it.value) }.map { it.range }.toList()
        for ((i, c) in text.withIndex()) {
            val word = linked.firstOrNull { i in it }
            when {
                word != null -> {
                    if (i == word.first) append('`')
                    append(c)
                    if (i == word.last) append('`')
                }
                c == '\r' || c == '\n' -> append(' ')
                c == '_' -> {
                    val inWord = i > 0 && i < text.length - 1 && text[i - 1].isLetterOrDigit() && text[i + 1].isLetterOrDigit()
                    if (!inWord) append('\\')
                    append(c)
                }
                c in ALWAYS_ESCAPED -> append('\\').append(c)
                else -> append(c)
            }
        }
    }

    /** [text] as a code span on one line: with more backticks around it than it has in a row, as Markdown asks for. */
    internal fun codeSpan(text: String): String {
        val line = text.replace('\r', ' ').replace('\n', ' ')
        val fence = "`".repeat((Regex("`+").findAll(line).maxOfOrNull { it.value.length } ?: 0) + 1)
        val pad = if (line.startsWith("`") || line.endsWith("`")) " " else ""
        return fence + pad + line + pad + fence
    }
}
