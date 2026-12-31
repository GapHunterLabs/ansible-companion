package dev.gaphunter.ansiblecompanion.completion

/**
 * Finds `{{ }}`/`{% %}`/
 * `{# #}` regions inside a chunk of YAML scalar text, purely as text --
 * no dependency on a real Jinja2 engine or Python. Deliberately does not
 * try to understand Jinja2 grammar beyond delimiter matching (no
 * expression parsing, no filter/tag validation) -- that would need a
 * real Jinja2 parser; this only has to tell the difference between
 * template syntax and plain YAML so the two can be highlighted
 * differently and grossly malformed template blocks can be flagged.
 *
 * Pure and testable on purpose (no PSI/VirtualFile), same split as
 * AnsibleFileDetector -> JinjaHighlightingAnnotator wires this to the
 * real editor.
 */
data class JinjaRegion(val range: IntRange, val kind: Kind) {
    enum class Kind { EXPRESSION, STATEMENT, COMMENT }
}

data class JinjaSyntaxIssue(val offset: Int, val message: String)

object JinjaExpressionDetector {

    data class ScanResult(val regions: List<JinjaRegion>, val issues: List<JinjaSyntaxIssue>)

    private class Delimiter(val open: String, val close: String, val kind: JinjaRegion.Kind)

    private val DELIMITERS = listOf(
        Delimiter("{{", "}}", JinjaRegion.Kind.EXPRESSION),
        Delimiter("{%", "%}", JinjaRegion.Kind.STATEMENT),
        Delimiter("{#", "#}", JinjaRegion.Kind.COMMENT),
    )

    private val RAW = Regex("""^\{%-?\s*raw\s*-?%}$""")
    private val END_RAW = Regex("""\{%-?\s*endraw\s*-?%}""")

    fun scan(text: String): ScanResult {
        val regions = mutableListOf<JinjaRegion>()
        val issues = mutableListOf<JinjaSyntaxIssue>()
        // Single `{` of YAML flow mappings still open: a `}}` that closes them isn't a Jinja closer.
        var flowDepth = 0
        var i = 0

        while (i < text.length) {
            val opener = DELIMITERS.firstOrNull { text.startsWith(it.open, i) }
            if (opener != null) {
                val closeIdx = findCloser(text, i + opener.open.length, opener)
                if (closeIdx == -1) {
                    issues += JinjaSyntaxIssue(i, "Unterminated Jinja2 ${opener.kind.name.lowercase()} (missing '${opener.close}')")
                    break // the rest of the text is inside the unterminated block, nothing more to find
                }
                val end = closeIdx + opener.close.length
                regions += JinjaRegion(i until end, opener.kind)
                i = end
                // {% raw %}: everything up to {% endraw %} is literal text, braces included.
                if (opener.kind == JinjaRegion.Kind.STATEMENT && RAW.matches(text.substring(regions.last().range.first, end))) {
                    val endRaw = END_RAW.find(text, i)
                    if (endRaw == null) {
                        issues += JinjaSyntaxIssue(regions.last().range.first, "Unterminated Jinja2 raw block (missing '{% endraw %}')")
                        break
                    }
                    regions += JinjaRegion(endRaw.range, JinjaRegion.Kind.STATEMENT)
                    i = endRaw.range.last + 1
                }
                continue
            }

            if (text.startsWith("}}", i) && flowDepth >= 2) {
                flowDepth -= 2
                i += 2
                continue
            }
            val strayCloser = DELIMITERS.firstOrNull { text.startsWith(it.close, i) }
            if (strayCloser != null && !(strayCloser.close == "}}" && flowDepth == 1)) {
                issues += JinjaSyntaxIssue(i, "Unexpected '${strayCloser.close}' without a matching '${strayCloser.open}'")
                i += strayCloser.close.length
                continue
            }

            when (text[i]) {
                '{' -> flowDepth++
                '}' -> if (flowDepth > 0) flowDepth--
            }
            i++
        }

        return ScanResult(regions, issues)
    }

    /**
     * Where [delimiter]'s closer is, starting at [from]. Inside an expression or a statement a closer within a quoted
     * string ('...' or "...", with backslash escapes) doesn't count, as in Jinja's own lexer, and neither does one
     * while a `{` is open: in `{{ base | combine({'a': {'b': 1}}) }}` the first `}}` ends two dictionaries. A comment
     * ends at the first `#}`. -1 when there's none.
     *
     * The text is the YAML source, and Ansible writes templates in double-quoted values (`msg: "{{ ... }}"`), where
     * `\"` reaches Jinja as `"`; so `\"` opens and closes a double-quoted Jinja string. Known limit: in a plain or
     * single-quoted value the same `\"` is a Jinja escape, and is read the same way.
     */
    private fun findCloser(text: String, from: Int, delimiter: Delimiter): Int {
        if (delimiter.kind == JinjaRegion.Kind.COMMENT) return text.indexOf(delimiter.close, from)
        var i = from
        var quote: Char? = null
        var openBraces = 0
        while (i < text.length) {
            val c = text[i]
            val yamlEscapedQuote = c == '\\' && text.getOrNull(i + 1) == '"'
            if (quote != null) {
                if (yamlEscapedQuote) {
                    if (quote == '"') quote = null
                    i += 2
                    continue
                }
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == quote) quote = null
            } else if (yamlEscapedQuote) {
                quote = '"'
                i += 2
                continue
            } else if (c == '\'' || c == '"') {
                quote = c
            } else if (openBraces == 0 && text.startsWith(delimiter.close, i)) {
                return i
            } else if (c == '{') {
                openBraces++
            } else if (c == '}' && openBraces > 0) {
                openBraces--
            }
            i++
        }
        return -1
    }
}
