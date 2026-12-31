package dev.gaphunter.ansiblecompanion.vault

import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.yaml.YAMLUtil
import org.jetbrains.yaml.psi.YAMLFile
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequence
import org.jetbrains.yaml.psi.YAMLValue

/**
 * Real platform test (spins up a lightweight in-memory project/editor,
 * headless) instead of runIde with mouse clicks. It verifies that the
 * action actually replaces the document's text, not just that the
 * cipher itself is correct (AnsibleVaultCipherTest already proves that
 * against the official vector).
 */
class VaultEditorOpsTest : BasePlatformTestCase() {

    fun testEncryptThenDecryptSelectionRoundTripsInRealEditor() {
        myFixture.configureByText("secrets.yml", "db_password: <selection>super-secret-123</selection>")
        val editor = myFixture.editor

        VaultEditorOps.encryptSelection(project, editor, "test-password")

        val afterEncrypt = editor.document.text
        assertTrue("the document should contain the vault header", afterEncrypt.contains("\$ANSIBLE_VAULT;1.1;AES256"))
        assertFalse("the plaintext secret should no longer be in the document", afterEncrypt.contains("super-secret-123"))

        val vaultStart = afterEncrypt.indexOf("\$ANSIBLE_VAULT")
        editor.selectionModel.setSelection(vaultStart, afterEncrypt.length)

        VaultEditorOps.decryptSelection(project, editor, "test-password")

        // Back as a quoted string: whatever the secret is (yes, 0123, null), Ansible reads it as that text.
        val afterDecrypt = editor.document.text
        assertEquals("db_password: 'super-secret-123'", afterDecrypt)
    }

    fun testWrongPasswordThrowsInsteadOfCorruptingDocument() {
        myFixture.configureByText("secrets.yml", "<selection>another-secret</selection>")
        val editor = myFixture.editor

        VaultEditorOps.encryptSelection(project, editor, "correct-password")
        editor.selectionModel.setSelection(0, editor.document.textLength)

        try {
            VaultEditorOps.decryptSelection(project, editor, "wrong-password")
            fail("should have thrown VaultFormatException")
        } catch (e: AnsibleVaultCipher.VaultFormatException) {
            assertTrue(editor.document.text.contains("\$ANSIBLE_VAULT"))
        }
    }

    fun `test decrypting half of a vault block fails and leaves the document alone`() {
        myFixture.configureByText("secrets.yml", "<selection>${"line of secret text\n".repeat(8)}</selection>")
        val editor = myFixture.editor
        VaultEditorOps.encryptSelection(project, editor, "pw-1")
        val encrypted = editor.document.text
        val lines = encrypted.lines()
        val half = lines.take(lines.size / 2).joinToString("\n")
        editor.selectionModel.setSelection(0, half.length)
        try {
            VaultEditorOps.decryptSelection(project, editor, "pw-1")
            fail("half a block decrypted")
        } catch (e: AnsibleVaultCipher.VaultFormatException) {
            // expected
        } catch (e: Exception) {
            fail("${e.javaClass.simpleName} instead of VaultFormatException: ${e.message}")
        }
        assertEquals(encrypted, editor.document.text)
    }

    fun `test encrypting an indented multi-line block keeps the rest of the file`() {
        val original = "a: 1\nsecret: |\n  l1\n  l2\n  l3\n  l4\n  l5\nb: 2\n"
        val start = original.indexOf("l1")
        val end = original.indexOf("l5") + 2
        myFixture.configureByText("vars.yml", original.substring(0, start) + "<selection>" + original.substring(start, end) + "</selection>" + original.substring(end))
        val editor = myFixture.editor
        VaultEditorOps.encryptSelection(project, editor, "pw-2")
        val text = editor.document.text
        assertTrue(text, text.startsWith("a: 1\nsecret: !vault |\n  \$ANSIBLE_VAULT;1.1;AES256\n") && text.endsWith("\nb: 2\n"))
        assertFalse(text.contains("l3"))
        val file = reparsed()
        assertVault(YAMLUtil.getQualifiedKeyInFile(file, "secret")?.value, "l1\nl2\nl3\nl4\nl5\n", "pw-2")
        assertEquals("1", YAMLUtil.getQualifiedKeyInFile(file, "a")?.valueText)
        assertEquals("2", YAMLUtil.getQualifiedKeyInFile(file, "b")?.valueText)

        selectValue("secret")
        VaultEditorOps.decryptSelection(project, editor, "pw-2")
        assertEquals(original, editor.document.text)
    }

    // A vault made outside the IDE from a file with Windows line breaks decrypts to text with CR
    // characters, which an IntelliJ document refuses. The plaintext has to go in with LF breaks.

    fun `test decrypting a vault whose plaintext has CRLF line breaks inserts LF text`() {
        val vault = AnsibleVaultCipher.encrypt("user: admin\r\npass: hunter2\r\n".toByteArray(Charsets.UTF_8), "pw-crlf")
        myFixture.configureByText("secrets.yml", "<selection>$vault</selection>")
        VaultEditorOps.decryptSelection(project, myFixture.editor, "pw-crlf")
        assertEquals("user: admin\npass: hunter2\n", myFixture.editor.document.text)
    }

    fun `test a lone carriage return and mixed line breaks are inserted as LF`() {
        val vault = AnsibleVaultCipher.encrypt("a\rb\r\nc\nd".toByteArray(Charsets.UTF_8), "pw-cr")
        myFixture.configureByText("secrets.yml", "<selection>$vault</selection>")
        VaultEditorOps.decryptSelection(project, myFixture.editor, "pw-cr")
        assertEquals("a\nb\nc\nd", myFixture.editor.document.text)
    }

    // Ansible reads a vault in a YAML file only as the whole file or as a value tagged !vault, written as a block
    // under its key. Each test below reads the result back with the YAML parser, not as text.

    fun `test encrypting a value writes a vault tag and an indented block that YAML reads back`() {
        myFixture.configureByText("vars.yml", "db_password: <selection>super-secret-123</selection>\nport: 5432\n")
        VaultEditorOps.encryptSelection(project, myFixture.editor, "pw-3")
        val text = myFixture.editor.document.text
        assertVaultLayout(text, "db_password: !vault |", 2)
        assertTrue(text, text.endsWith("\nport: 5432\n"))
        val file = reparsed()
        assertVault(YAMLUtil.getQualifiedKeyInFile(file, "db_password")?.value, "super-secret-123", "pw-3")
        assertEquals("5432", YAMLUtil.getQualifiedKeyInFile(file, "port")?.valueText)
    }

    fun `test a nested value is indented under its own key`() {
        myFixture.configureByText("vars.yml", "db:\n  user: admin\n  pass: <selection>s3cret</selection>\nport: 1\n")
        VaultEditorOps.encryptSelection(project, myFixture.editor, "pw-4")
        assertVaultLayout(myFixture.editor.document.text, "  pass: !vault |", 4)
        val file = reparsed()
        assertVault(YAMLUtil.getQualifiedKeyInFile(file, "db", "pass")?.value, "s3cret", "pw-4")
        assertEquals("admin", YAMLUtil.getQualifiedKeyInFile(file, "db", "user")?.valueText)
        assertEquals("1", YAMLUtil.getQualifiedKeyInFile(file, "port")?.valueText)
    }

    fun `test a list item is encrypted in place`() {
        myFixture.configureByText("vars.yml", "passwords:\n  - <selection>first</selection>\n  - second\n")
        VaultEditorOps.encryptSelection(project, myFixture.editor, "pw-5")
        assertVaultLayout(myFixture.editor.document.text, "  - !vault |", 4)
        val items = (YAMLUtil.getQualifiedKeyInFile(reparsed(), "passwords")?.value as YAMLSequence).items
        assertEquals(2, items.size)
        assertVault(items[0].value, "first", "pw-5")
        assertEquals("second", items[1].value?.text)
    }

    fun `test the secret of a quoted value is its text without the quotes`() {
        val cases = listOf(
            "\"<selection>s3cret</selection>\"" to "s3cret",
            "<selection>'it''s'</selection>" to "it's",
            "<selection>\"tab\\there\"</selection>" to "tab\there",
        )
        for ((source, secret) in cases) {
            myFixture.configureByText("vars.yml", "pass: $source\nnext: 1\n")
            VaultEditorOps.encryptSelection(project, myFixture.editor, "pw-6")
            assertVaultLayout(myFixture.editor.document.text, "pass: !vault |", 2)
            val file = reparsed()
            assertVault(YAMLUtil.getQualifiedKeyInFile(file, "pass")?.value, secret, "pw-6")
            assertEquals("1", YAMLUtil.getQualifiedKeyInFile(file, "next")?.valueText)
        }
    }

    fun `test selecting the whole line encrypts its value`() {
        myFixture.configureByText("vars.yml", "<selection>pass: s3cret</selection>\nnext: 1\n")
        VaultEditorOps.encryptSelection(project, myFixture.editor, "pw-7")
        assertVaultLayout(myFixture.editor.document.text, "pass: !vault |", 2)
        assertVault(YAMLUtil.getQualifiedKeyInFile(reparsed(), "pass")?.value, "s3cret", "pw-7")
    }

    fun `test a comment after the value moves to the vault line`() {
        myFixture.configureByText("vars.yml", "pass: <selection>s3cret</selection>  # rotate yearly\nnext: 1\n")
        VaultEditorOps.encryptSelection(project, myFixture.editor, "pw-8")
        assertVaultLayout(myFixture.editor.document.text, "pass: !vault | # rotate yearly", 2)
        assertVault(YAMLUtil.getQualifiedKeyInFile(reparsed(), "pass")?.value, "s3cret", "pw-8")
    }

    fun `test a value written by ansible-vault encrypt_string decrypts in place`() {
        val vault = AnsibleVaultCipher.encrypt("s3cret".toByteArray(), "pw-9")
        val text = "pass: !vault |\n" + vault.lines().joinToString("\n") { "          $it" } + "\nnext: 1\n"
        for (selection in listOf("the whole value", "the block only")) {
            myFixture.configureByText("vars.yml", text)
            if (selection == "the whole value") {
                selectValue("pass")
            } else {
                myFixture.editor.selectionModel.setSelection(text.indexOf("\$ANSIBLE"), text.indexOf("\nnext"))
            }
            VaultEditorOps.decryptSelection(project, myFixture.editor, "pw-9")
            assertEquals(selection, "pass: 's3cret'\nnext: 1\n", myFixture.editor.document.text)
            reparsed()
        }
    }

    fun `test the whole file is still encrypted as one vault`() {
        myFixture.configureByText("vault.yml", "<selection>user: admin\npass: s3cret\n</selection>")
        VaultEditorOps.encryptSelection(project, myFixture.editor, "pw-10")
        val text = myFixture.editor.document.text
        assertTrue(text, text.startsWith("\$ANSIBLE_VAULT;1.1;AES256\n"))
        assertEquals("user: admin\npass: s3cret\n", String(AnsibleVaultCipher.decrypt(text, "pw-10"), Charsets.UTF_8))
    }

    private fun reparsed(): YAMLFile {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val file = myFixture.file as YAMLFile
        val errors = PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java).map { it.errorDescription }
        assertEquals("the file no longer parses as YAML:\n${myFixture.editor.document.text}", emptyList<String>(), errors)
        return file
    }

    private fun assertVault(value: YAMLValue?, plaintext: String, password: String) {
        assertNotNull("no value", value)
        assertEquals("the value isn't tagged !vault", "!vault", value!!.tag?.text)
        val vaultText = (value as YAMLScalar).textValue
        assertEquals(plaintext, String(AnsibleVaultCipher.decrypt(vaultText, password), Charsets.UTF_8))
    }

    /** The layout ansible-vault encrypt_string writes: the tag on the key's line, then the block indented under it. */
    private fun assertVaultLayout(text: String, headerLine: String, indent: Int) {
        val lines = text.lines()
        val at = lines.indexOf(headerLine)
        assertTrue("no line '$headerLine' in:\n$text", at >= 0)
        val pad = " ".repeat(indent)
        assertEquals(text, pad + "\$ANSIBLE_VAULT;1.1;AES256", lines[at + 1])
        val hex = lines.drop(at + 2).takeWhile { line ->
            line.length > indent && line.startsWith(pad) && line.substring(indent).all { it in "0123456789abcdef" }
        }
        assertTrue("no hex lines under the header in:\n$text", hex.isNotEmpty())
        assertTrue(text, hex.all { it.length - indent <= 80 })
    }

    /** Selects a key's value, its tag included, the way a user would before decrypting it. */
    private fun selectValue(vararg key: String) {
        val value = YAMLUtil.getQualifiedKeyInFile(reparsed(), *key)!!.value!!
        val start = value.textRange.startOffset
        myFixture.editor.selectionModel.setSelection(start, start + value.text.trimEnd().length)
    }
}
