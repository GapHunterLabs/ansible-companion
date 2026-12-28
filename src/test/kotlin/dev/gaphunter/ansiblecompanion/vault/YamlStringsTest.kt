package dev.gaphunter.ansiblecompanion.vault

import org.junit.Assert.assertEquals
import org.junit.Test

/** The exact text a decrypted value is written back as. VaultYamlValueTest reads each form back with the YAML parser. */
class YamlStringsTest {

    private fun value(text: String, indent: Int = 2, anchor: String? = null, comment: String? = null, atEnd: Boolean = false) =
        YamlStrings.value(text, indent, anchor, comment, atEnd)

    @Test
    fun oneLineGoesInSingleQuotes() {
        assertEquals(" 's3cret'", value("s3cret"))
        assertEquals(" 'it''s'", value("it's"))
        assertEquals(" ''", value(""))
        assertEquals(" 'yes'", value("yes"))
        assertEquals(" '0123'", value("0123"))
        assertEquals(" 'null'", value("null"))
        assertEquals(" '  spaced  '", value("  spaced  "))
        assertEquals(" 'tab\there'", value("tab\there"))
        assertEquals(" 'a: b # c'", value("a: b # c"))
        val emoji = String(Character.toChars(0x1F600))
        assertEquals(" 'smile $emoji'", value("smile $emoji"))
    }

    @Test
    fun theAnchorAndTheCommentAreKept() {
        assertEquals(" &p 's3cret' # rotate", value("s3cret", anchor = "&p", comment = "# rotate"))
        assertEquals(" &p |-\n  a\n  b", value("a\nb", anchor = "&p"))
        assertEquals(" | # note\n  a\n  b", value("a\nb\n", comment = "# note"))
    }

    @Test
    fun severalLinesGoInALiteralBlock() {
        assertEquals(" |\n  l1\n  l2", value("l1\nl2\n"))
        assertEquals(" |-\n  l1\n  l2", value("l1\nl2"))
        assertEquals(" |\n    l1\n    l2", value("l1\nl2\n", indent = 4))
        assertEquals(" |\n  a\n\n  b", value("a\n\nb\n"))
        assertEquals(" |\n  first\n    indented later", value("first\n  indented later\n"))
        assertEquals(" |\n  one line", value("one line\n"))
    }

    @Test
    fun aBlockThatEndsTheDocumentKeepsItsFinalLineBreak() {
        assertEquals(" |\n  l1\n  l2\n", value("l1\nl2\n", atEnd = true))
        assertEquals(" |-\n  l1\n  l2", value("l1\nl2", atEnd = true))
        assertEquals(" 'x'", value("x", atEnd = true))
    }

    @Test
    fun whatABlockCantHoldGoesInDoubleQuotes() {
        assertEquals(" \"a\\n\\n\"", value("a\n\n"))
        assertEquals(" \"\\n\"", value("\n"))
        assertEquals(" \"\\n\\n\"", value("\n\n"))
        // An empty first line, or a line of only spaces: YAML reads such a block, the IDE's text value can get it wrong.
        assertEquals(" \"\\n\\na\\n\"", value("\n\na\n"))
        assertEquals(" \"\\na\"", value("\na"))
        assertEquals(" \"a\\n  \\nb\"", value("a\n  \nb"))
        assertEquals(" \"a\\n \\nb\\n\"", value("a\n \nb\n"))
        assertEquals(" \" lead\\nx\"", value(" lead\nx"))
        assertEquals(" \"\\tlead\\nx\"", value("\tlead\nx"))
        assertEquals(" \"x\\n  \"", value("x\n  "))
        assertEquals(" \"a\\\"b\\\\c\\n\\n\"", value("a\"b\\c\n\n"))
    }

    @Test
    fun controlCharactersAndYaml11LineBreaksAreEscaped() {
        assertEquals(" \"bell\\x07\"", value("bell" + Char(7)))
        assertEquals(" \"nul\\0\"", value("nul" + Char(0)))
        assertEquals(" \"del\\x7F\"", value("del" + Char(0x7F)))
        assertEquals(" \"nel\\x85\"", value("nel" + Char(0x85)))
        assertEquals(" \"esc\\x1B\"", value("esc" + Char(0x1B)))
        assertEquals(" \"ls\\" + "u2028\"", value("ls" + Char(0x2028)))
        assertEquals(" \"ps\\" + "u2029\"", value("ps" + Char(0x2029)))
        assertEquals(" \"bom\\" + "uFEFF\"", value("bom" + Char(0xFEFF)))
        assertEquals(" \"two\\nlines\\x07\"", value("two\nlines" + Char(7)))
    }
}
