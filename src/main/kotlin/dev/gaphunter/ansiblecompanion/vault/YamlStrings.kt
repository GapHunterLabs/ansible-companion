package dev.gaphunter.ansiblecompanion.vault

/**
 * A decrypted value written back into YAML so that YAML reads it as exactly the decrypted text, whatever it is: `yes`,
 * `0123` and `null` stay strings.
 *
 * - One line goes in single quotes.
 * - Several lines go in a literal block (`|`, or `|-` without a final line break) when a block holds the text exactly.
 * - Anything else goes in double quotes with escapes: control characters, the characters YAML 1.1 reads as line breaks
 *   (U+0085, U+2028, U+2029), a byte order mark, a first line that is empty or starts with a space or a tab, a line of
 *   spaces only, more than one final line break, or a text that is only line breaks. A block with an empty first line
 *   or a line of spaces is valid YAML, but the IDE's text value of such a block can be wrong (see VaultEditorOps).
 */
internal object YamlStrings {

    /** What follows `key:` or `-`: a space, the anchor if any, the string, then the comment if any. */
    fun value(text: String, indent: Int, anchor: String?, comment: String?, atEndOfDocument: Boolean): String {
        val lead = " " + (anchor?.let { "$it " } ?: "")
        val tail = comment?.let { " $it" } ?: ""
        if ('\n' !in text && text.all { it == '\t' || printable(it) }) return lead + singleQuoted(text) + tail
        literalBlock(text, indent)?.let { (header, body) ->
            // A block that ends the document still needs its final line break to keep it.
            val finalBreak = if (atEndOfDocument && header == "|") "\n" else ""
            return "$lead$header$tail\n$body$finalBreak"
        }
        return lead + doubleQuoted(text) + tail
    }

    fun singleQuoted(text: String): String = "'" + text.replace("'", "''") + "'"

    /** The header (`|` or `|-`) and the lines indented [indent], or null when a block can't hold [text] exactly. */
    fun literalBlock(text: String, indent: Int): Pair<String, String>? {
        if ('\n' !in text) return null
        val content = text.trimEnd('\n')
        val finalBreaks = text.length - content.length
        if (content.isEmpty() || finalBreaks > 1) return null
        val lines = content.split('\n')
        val first = lines.first()
        if (first.isEmpty() || first[0] == ' ' || first[0] == '\t') return null
        if (lines.any { it.isNotEmpty() && it.isBlank() } || lines.last().isBlank()) return null
        if (lines.any { line -> line.any { it != '\t' && !printable(it) } }) return null
        val pad = " ".repeat(indent)
        val body = lines.joinToString("\n") { if (it.isEmpty()) "" else pad + it }
        return (if (finalBreaks == 1) "|" else "|-") to body
    }

    fun doubleQuoted(text: String): String {
        val out = StringBuilder(text.length + 2).append('"')
        for (ch in text) {
            when (ch.code) {
                0x22 -> out.append("\\\"")
                0x5C -> out.append("\\\\")
                0x0A -> out.append("\\n")
                0x09 -> out.append("\\t")
                0x0D -> out.append("\\r")
                0x00 -> out.append("\\0")
                else -> when {
                    printable(ch) -> out.append(ch)
                    ch.code < 0x100 -> out.append("\\x%02X".format(ch.code))
                    else -> out.append("\\u%04X".format(ch.code))
                }
            }
        }
        return out.append('"').toString()
    }

    /** A character YAML takes as it is inside a scalar, other than tab and the line breaks. */
    private fun printable(ch: Char): Boolean {
        val code = ch.code
        return code in 0x20..0x7E ||
            (code in 0xA0..0xD7FF && code != 0x2028 && code != 0x2029) ||
            (code in 0xE000..0xFFFD && code != 0xFEFF) ||
            ch.isSurrogate()
    }
}
