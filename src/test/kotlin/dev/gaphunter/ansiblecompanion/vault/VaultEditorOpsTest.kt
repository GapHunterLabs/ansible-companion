package dev.gaphunter.ansiblecompanion.vault

import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * Real platform test (spins up a lightweight in-memory project/editor,
 * headless) instead of runIde with mouse clicks — verifies that the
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

        val afterDecrypt = editor.document.text
        assertEquals("db_password: super-secret-123", afterDecrypt)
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
        val before = "a: 1\nsecret: |\n  "
        val after = "\nb: 2\n"
        val secret = "l1\n  l2\n  l3\n  l4\n  l5"
        myFixture.configureByText("vars.yml", "$before<selection>$secret</selection>$after")
        val editor = myFixture.editor
        VaultEditorOps.encryptSelection(project, editor, "pw-2")
        val text = editor.document.text
        assertTrue(text, text.startsWith(before) && text.endsWith(after))
        assertFalse(text.contains("l3"))
        editor.selectionModel.setSelection(before.length, text.length - after.length)
        VaultEditorOps.decryptSelection(project, editor, "pw-2")
        assertEquals("$before$secret$after", editor.document.text)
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
}
