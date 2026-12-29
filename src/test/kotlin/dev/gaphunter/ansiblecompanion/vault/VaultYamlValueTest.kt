package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.yaml.YAMLUtil
import org.jetbrains.yaml.psi.YAMLFile
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequence

/**
 * Encrypting a value in a YAML file and decrypting it back: what is refused and why, the shapes a value can have
 * (on the next line, with an anchor, a tag, a comment, a block), and every decrypted form read back by the YAML parser.
 */
class VaultYamlValueTest : BasePlatformTestCase() {

    private fun open(text: String) = myFixture.configureByText("vars.yml", text)

    private fun text() = myFixture.editor.document.text

    private fun encrypt(password: String = "pw") = VaultEditorOps.encryptSelection(project, myFixture.editor, password)

    private fun decrypt(password: String = "pw") = VaultEditorOps.decryptSelection(project, myFixture.editor, password)

    private fun reparsed(): YAMLFile {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val file = myFixture.file as YAMLFile
        val errors = PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java).map { it.errorDescription }
        assertEquals("the file no longer parses as YAML:\n${text()}", emptyList<String>(), errors)
        return file
    }

    private fun scalar(vararg key: String): YAMLScalar = YAMLUtil.getQualifiedKeyInFile(reparsed(), *key)!!.value as YAMLScalar

    private fun selectValue(vararg key: String) {
        val value = YAMLUtil.getQualifiedKeyInFile(reparsed(), *key)!!.value!!
        val start = value.textRange.startOffset
        myFixture.editor.selectionModel.setSelection(start, start + value.text.trimEnd().length)
    }

    private fun assertRefused(expected: String, action: () -> Unit) {
        val before = text()
        try {
            action()
            fail("not refused:\n${text()}")
        } catch (e: VaultEditorOps.Refused) {
            assertEquals(expected, e.message)
        }
        assertEquals(before, text())
    }

    private fun assertEncryptedUnder(headerLine: String, indent: Int) {
        val lines = text().lines()
        val at = lines.indexOf(headerLine)
        assertTrue("no line '$headerLine' in:\n${text()}", at >= 0)
        assertEquals(text(), " ".repeat(indent) + "\$ANSIBLE_VAULT;1.1;AES256", lines[at + 1])
        assertTrue("a line ends with a space:\n${text()}", lines.none { it.endsWith(" ") })
    }

    // Refused, document unchanged

    fun `test part of a value is refused`() {
        open("msg: <selection>hello</selection> world\n")
        assertRefused(VaultEditorOps.SELECT_ONE_VALUE) { encrypt() }
    }

    fun `test two keys at once are refused`() {
        open("<selection>a: 1\nb: 2</selection>\nc: 3\n")
        assertRefused(VaultEditorOps.SELECT_ONE_VALUE) { encrypt() }
    }

    fun `test the key alone is refused`() {
        open("<selection>pass</selection>: s3cret\n")
        assertRefused(VaultEditorOps.SELECT_ONE_VALUE) { encrypt() }
    }

    fun `test a value inside a flow mapping or a flow sequence is refused`() {
        open("db: {user: admin, pass: <selection>s3cret</selection>}\n")
        assertRefused(VaultEditorOps.IN_FLOW) { encrypt() }
        open("pw: [<selection>a</selection>, b]\n")
        assertRefused(VaultEditorOps.IN_FLOW) { encrypt() }
    }

    fun `test a value that is already a vault is refused`() {
        open("pass: <selection>s3cret</selection>\nnext: 1\n")
        encrypt()
        selectValue("pass")
        assertRefused(VaultEditorOps.ALREADY_VAULT) { encrypt() }
    }

    fun `test a vault value with its anchor written first is still a vault`() {
        // Written by hand or by another tool: YAML takes the anchor before the tag, and the IDE's YAMLValue.getTag()
        // doesn't see a tag there.
        val vault = AnsibleVaultCipher.encrypt("s3cret".toByteArray(), "pw")
        open("pass: &p !vault |\n" + vault.lines().joinToString("\n") { "  $it" } + "\nother: *p\n")
        selectValue("pass")
        assertRefused(VaultEditorOps.ALREADY_VAULT) { encrypt() }
        selectValue("pass")
        decrypt()
        assertEquals("pass: &p 's3cret'\nother: *p\n", text())
    }

    fun `test a block that keeps its trailing blank lines is refused`() {
        open("a: 1\nsecret: |+\n  l1\n\nb: 2\n")
        selectValue("secret")
        assertRefused(VaultEditorOps.KEEPS_BREAKS) { encrypt() }
        open("a: 1\nsecret: >+2\n  l1\n\nb: 2\n")
        selectValue("secret")
        assertRefused(VaultEditorOps.KEEPS_BREAKS) { encrypt() }
    }

    fun `test a block whose first line is blank is refused, and a blank line further down is not`() {
        val message = "This block starts with a blank line. Remove it first, or select the whole file."
        for (yaml in listOf("a: 1\nsecret: |\n\n  l1\nb: 2\n", "a: 1\nsecret: >-\n  \n  l1\nb: 2\n")) {
            open(yaml)
            selectValue("secret")
            assertRefused(message) { encrypt() }
        }
        open("a: 1\nsecret: |\n  l1\n\n  l2\nb: 2\n")
        selectValue("secret")
        encrypt()
        assertEncryptedUnder("secret: !vault |", 2)
        assertEquals("l1\n\nl2\n", String(AnsibleVaultCipher.decrypt(scalar("secret").textValue, "pw"), Charsets.UTF_8))
        assertEquals("2", YAMLUtil.getQualifiedKeyInFile(reparsed(), "b")?.valueText)
    }

    fun `test a block with a line of only spaces is refused, and the indentation of the next key is not such a line`() {
        for (yaml in listOf(
            "a: 1\nsecret: |-\n  l1\n    \n  l2\nb: 2\n",
            "a: 1\nsecret: |\n  l1\n  \n  l2\nb: 2\n",
            "a: 1\nsecret: |\n  l1\n    \nb: 2\n",
            "a: 1\nsecret: |\n  l1\n  \nb: 2\n",
        )) {
            open(yaml)
            selectValue("secret")
            assertRefused(VaultEditorOps.SPACES_ONLY_LINE) { encrypt() }
        }
        val nested = "db:\n  cert: |\n    line1\n    line2\n  user: admin\n"
        open(nested)
        selectValue("db", "cert")
        encrypt()
        assertEncryptedUnder("  cert: !vault |", 4)
        assertEquals("line1\nline2\n", String(AnsibleVaultCipher.decrypt(scalar("db", "cert").textValue, "pw"), Charsets.UTF_8))
    }

    fun `test a file with YAML errors is refused unless the whole file is selected`() {
        // Two tags on one node is a parse error for the platform's YAML parser.
        open("b: <selection>x</selection>\nc: !one !two y\n")
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        assertTrue("precondition: the parser sees no error", PsiTreeUtil.hasErrorElements(myFixture.file))
        assertRefused(VaultEditorOps.BROKEN_YAML) { encrypt() }
        open("<selection>b: x\nc: !one !two y\n</selection>")
        encrypt()
        assertTrue(text(), text().startsWith("\$ANSIBLE_VAULT;1.1;AES256\n"))
    }

    fun `test two comments around one value are refused`() {
        open("pass: # one\n  <selection>s3cret</selection> # two\nnext: 1\n")
        assertRefused(VaultEditorOps.TOO_MANY_COMMENTS) { encrypt() }
    }

    fun `test a whitespace selection is refused`() {
        open("a:<selection>   </selection>1\n")
        assertRefused(VaultEditorOps.SELECT_TEXT) { encrypt() }
        assertRefused(VaultEditorOps.SELECT_VAULT) { decrypt() }
    }

    fun `test decrypting a value that isn't a vault is refused`() {
        open("pass: <selection>s3cret</selection>\n")
        assertRefused(VaultEditorOps.SELECT_VAULT) { decrypt() }
        open("pass: !vault <selection>s3cret</selection>\n")
        assertRefused(VaultEditorOps.SELECT_VAULT) { decrypt() }
    }

    fun `test a plan made before the file changed is refused`() {
        open("pass: <selection>s3cret</selection>\n")
        val plan = VaultEditorOps.planEncrypt(project, myFixture.editor)
        WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.insertString(0, "# new\n") }
        assertRefused(VaultEditorOps.FILE_CHANGED) { VaultEditorOps.encrypt(project, myFixture.editor, plan, "pw".toByteArray(), null) }
    }

    fun `test a damaged vault value is a format error and leaves the document alone`() {
        open("pass: <selection>s3cret</selection>\n")
        encrypt()
        val damaged = text().replaceFirst(Regex("(\n  [0-9a-f]{10})[0-9a-f]"), "$1z")
        WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.setText(damaged) }
        selectValue("pass")
        try {
            decrypt()
            fail("a damaged block decrypted")
        } catch (e: AnsibleVaultCipher.VaultFormatException) {
            // expected
        }
        assertEquals(damaged, text())
    }

    // The shapes a value can have

    fun `test a value on the line after its key`() {
        open("pass:\n  <selection>s3cret</selection>\nnext: 1\n")
        encrypt()
        assertEncryptedUnder("pass: !vault |", 2)
        assertEquals("1", YAMLUtil.getQualifiedKeyInFile(reparsed(), "next")?.valueText)
        selectValue("pass")
        decrypt()
        assertEquals("pass: 's3cret'\nnext: 1\n", text())
    }

    fun `test a comment between the key and the value moves to the vault line`() {
        open("pass: # rotated 2026\n  <selection>s3cret</selection>\nnext: 1\n")
        encrypt()
        assertEncryptedUnder("pass: !vault | # rotated 2026", 2)
        selectValue("pass")
        decrypt()
        assertEquals("pass: 's3cret' # rotated 2026\nnext: 1\n", text())
    }

    fun `test the whole line with a comment at its end`() {
        open("<selection>pass: s3cret # c</selection>\nnext: 1\n")
        encrypt()
        assertEncryptedUnder("pass: !vault | # c", 2)
        assertEquals("1", YAMLUtil.getQualifiedKeyInFile(reparsed(), "next")?.valueText)
    }

    fun `test an anchor is kept and its alias still resolves`() {
        open("pass: &p <selection>s3cret</selection>\nother: *p\n")
        encrypt()
        assertEncryptedUnder("pass: !vault &p |", 2)
        assertEquals("!vault", scalar("pass").tag?.text)
        assertTrue(text(), text().endsWith("\nother: *p\n"))
        reparsed()
        selectValue("pass")
        decrypt()
        assertEquals("pass: &p 's3cret'\nother: *p\n", text())
    }

    fun `test another tag is replaced by the vault tag`() {
        open("pass: !!str <selection>s3cret</selection>\n")
        encrypt()
        assertEncryptedUnder("pass: !vault |", 2)
        assertEquals("s3cret", String(AnsibleVaultCipher.decrypt(scalar("pass").textValue, "pw"), Charsets.UTF_8))
    }

    fun `test spaces after the value don't end up in the block`() {
        open("pass: <selection>s3cret</selection>   \nnext: 1\n")
        encrypt()
        assertEncryptedUnder("pass: !vault |", 2)
        assertEquals("s3cret", String(AnsibleVaultCipher.decrypt(scalar("pass").textValue, "pw"), Charsets.UTF_8))
    }

    fun `test a block with a comment on its header goes back the way it was`() {
        val original = "secret: | # note\n  l1\n  l2\nb: 2\n"
        open(original)
        selectValue("secret")
        encrypt()
        assertEncryptedUnder("secret: !vault | # note", 2)
        selectValue("secret")
        decrypt()
        assertEquals(original, text())
    }

    fun `test a folded block comes back as a literal block of the same text`() {
        open("msg: >\n  a\n  b\nnext: 1\n")
        selectValue("msg")
        encrypt()
        selectValue("msg")
        decrypt()
        assertEquals("msg: |\n  a b\nnext: 1\n", text())
        assertEquals("a b\n", VaultEditorOps.yamlValue(scalar("msg")))
    }

    fun `test a nested block goes back to its own indentation`() {
        val original = "db:\n  cert: |\n    line1\n    line2\n  user: admin\n"
        open(original)
        selectValue("db", "cert")
        encrypt()
        assertEncryptedUnder("  cert: !vault |", 4)
        assertEquals("admin", YAMLUtil.getQualifiedKeyInFile(reparsed(), "db", "user")?.valueText)
        selectValue("db", "cert")
        decrypt()
        assertEquals(original, text())
    }

    fun `test a key inside a list item and a whole list item`() {
        open("users:\n  - name: x\n    password: <selection>p</selection>\n")
        encrypt()
        assertEncryptedUnder("    password: !vault |", 6)
        reparsed()
        open("tokens:\n  <selection>- first</selection>\n  - second\n")
        encrypt()
        assertEncryptedUnder("  - !vault |", 4)
        val items = (YAMLUtil.getQualifiedKeyInFile(reparsed(), "tokens")!!.value as YAMLSequence).items
        assertEquals("first", String(AnsibleVaultCipher.decrypt((items[0].value as YAMLScalar).textValue, "pw"), Charsets.UTF_8))
        assertEquals("second", items[1].value?.text)
    }

    fun `test a file that isn't YAML is encrypted as text, as before`() {
        myFixture.configureByText("notes.txt", "token = <selection>s3cret</selection>\n")
        encrypt()
        assertTrue(text(), text().startsWith("token = \$ANSIBLE_VAULT;1.1;AES256\n"))
    }

    fun `test vault text written in place without the tag still decrypts`() {
        val vault = AnsibleVaultCipher.encrypt("s3cret".toByteArray(), "pw")
        open("pass: \"<selection>$vault</selection>\"\n")
        decrypt()
        assertEquals("pass: \"s3cret\"\n", text())
    }

    // The text of a block, as YAML reads it

    fun `test a block value is the text that PyYAML reads for it`() {
        // Each expected text is what PyYAML 6.0.3, the parser Ansible uses, gives the value of `a`.
        val cases = listOf(
            "a: |\n  l1\n  l2\nb: 1\n" to "l1\nl2\n",
            "a: |\n  l1\n  l2\n" to "l1\nl2\n",
            "a: |\n  l1\n  l2" to "l1\nl2",
            "a: |\n  l1\n  l2\n\n\nb: 1\n" to "l1\nl2\n",
            "a: |\n  l1\n\n  l2\nb: 1\n" to "l1\n\nl2\n",
            "a: |\nb: 1\n" to "",
            "a: |\n\n\nb: 1\n" to "",
            "a: |-\n  l1\n  l2\n\nb: 1\n" to "l1\nl2",
            "a: >\n  a\n  b\nb: 1\n" to "a b\n",
            "a: >-\n  a\n  b\nb: 1\n" to "a b",
            "a: >\n  a\n  b\n\n\nb: 1\n" to "a b\n",
            "a: | # note\n  l1\nb: 1\n" to "l1\n",
            "a: |2\n  l1\nb: 1\n" to "l1\n",
            "a: |2-\n  l1\nb: 1\n" to "l1",
            "a: |-2\n  l1\nb: 1\n" to "l1",
            "a: &p !!str |\n  l1\nb: *p\n" to "l1\n",
            "a: !!str &p |\n  l1\nb: *p\n" to "l1\n",
        )
        // No text rather than a wrong one. `|+` and `>+` keep every trailing blank line, which isn't worked out. The
        // IDE's text value reads `|` then two blank lines then `a` as `\na\n` (PyYAML: `\n\na\n`), and joins a line of
        // only spaces, longer than the indentation, to the line before it. Any blank first line, and any line of only
        // spaces in the block or right after it, is refused.
        val unread = listOf(
            "a: |+\n  l1\n  l2\n\n\nb: 1\n", "a: >+2\n  l1\n\nb: 1\n",
            "a: |\n\n  a\nb: 1\n", "a: |\n\n\n  a\nb: 1\n", "a: >\n\n  a\nb: 1\n", "a: |-\n  \n  a\nb: 1\n",
            "a: |-\n  a\n    \n  b\nb: 1\n", "a: |\n  l1\n  \n  l2\nb: 1\n", "a: |\n  x\n    \nb: 1\n",
            "a: |\n  x\n  \nb: 1\n",
        )
        val mismatches = mutableListOf<String>()
        for ((yaml, expected) in cases + unread.map { it to null }) {
            open(yaml)
            val read = VaultEditorOps.yamlValue(scalar("a"))
            if (read != expected) mismatches += "${show(yaml)}: expected ${expected?.let(::show)}, read ${read?.let(::show)}"
        }
        assertEquals(mismatches.joinToString("\n"), 0, mismatches.size)
    }

    private fun show(text: String) = "'" + text.replace("\n", "\\n").replace("\t", "\\t") + "'"

    // Every decrypted form, read back by the YAML parser

    fun `test every decrypted form reads back as exactly the decrypted text`() {
        val texts = listOf(
            "s3cret", "it's", "", "yes", "0123", "null", "  spaced  ", "tab\there", "a: b # c",
            "l1\nl2\n", "l1\nl2", "a\n\nb\n", "\n\na\n", "\na", "a\n  \nb", "a\n \nb\n", "first\n  indented later\n",
            "a\n\n", "\n", " lead\nx", "\tlead\nx", "x\n  ", "a\"b\\c\n\n",
        )
        // Every form is tried, and every mismatch is reported at once.
        val mismatches = mutableListOf<String>()
        for (secret in texts) {
            val vault = AnsibleVaultCipher.encrypt(secret.toByteArray(), "pw")
            open("pass: !vault |\n" + vault.lines().joinToString("\n") { "  $it" } + "\nnext: 1\n")
            try {
                selectValue("pass")
                decrypt()
                val read = VaultEditorOps.yamlValue(scalar("pass"))
                val next = YAMLUtil.getQualifiedKeyInFile(reparsed(), "next")?.valueText
                if (read != secret || next != "1") {
                    mismatches += "${show(secret)}: read ${read?.let(::show)}, next $next, in ${show(text())}"
                }
            } catch (e: AssertionError) {
                mismatches += "${show(secret)}: ${e.message}"
            } catch (e: Exception) {
                mismatches += "${show(secret)}: ${e.javaClass.simpleName} ${e.message}"
            }
        }
        assertEquals(mismatches.joinToString("\n"), 0, mismatches.size)
    }

    // Through the actions

    fun `test a refused selection never asks for the password`() {
        val messages = mutableListOf<String>()
        val savedDialog = TestDialogManager.setTestDialog { message -> messages += message; Messages.OK }
        val savedAsk = VaultPasswordPrompt.ask
        val savedAskToEncrypt = VaultPasswordPrompt.askToEncrypt
        var asked = 0
        VaultPasswordPrompt.ask = { asked++; null }
        VaultPasswordPrompt.askToEncrypt = { _, _ -> asked++; null }
        try {
            open("msg: <selection>hello</selection> world\n")
            val event = TestActionEvent.createTestEvent(
                SimpleDataContext.builder().add(CommonDataKeys.EDITOR, myFixture.editor).add(CommonDataKeys.PROJECT, project).build(),
            )
            EncryptSelectionAction().actionPerformed(event)
            DecryptSelectionAction().actionPerformed(event)
        } finally {
            VaultPasswordPrompt.ask = savedAsk
            VaultPasswordPrompt.askToEncrypt = savedAskToEncrypt
            TestDialogManager.setTestDialog(savedDialog ?: TestDialog.DEFAULT)
        }
        assertEquals(0, asked)
        assertEquals(listOf(VaultEditorOps.SELECT_ONE_VALUE, VaultEditorOps.SELECT_VAULT), messages)
        assertEquals("msg: hello world\n", text())
    }
}
