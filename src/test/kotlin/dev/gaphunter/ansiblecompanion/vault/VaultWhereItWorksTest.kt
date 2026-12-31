package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * Where the two Vault actions show and what they refuse. A role vaults whole files of any kind, so Decrypt shows
 * wherever the selection touches a vault, and Encrypt, in a file that isn't YAML or plain text, only for the whole
 * file. Content that isn't text and a file that already is a vault are refused, and the file stays as it was.
 */
class VaultWhereItWorksTest : BasePlatformTestCase() {
    private val messages = mutableListOf<String>()
    private var savedDialog: TestDialog? = null
    private lateinit var savedAsk: (String) -> CharArray?
    private lateinit var savedAskToEncrypt: (String, String?) -> EncryptAnswer?
    private var asked = 0

    override fun setUp() {
        super.setUp()
        savedDialog = TestDialogManager.setTestDialog { message -> messages += message; Messages.OK }
        savedAsk = VaultPasswordPrompt.ask
        savedAskToEncrypt = VaultPasswordPrompt.askToEncrypt
        VaultPasswordPrompt.ask = { asked++; "pw".toCharArray() }
        VaultPasswordPrompt.askToEncrypt = { _, _ -> asked++; EncryptAnswer("pw".toCharArray(), "pw".toCharArray(), "") }
    }

    override fun tearDown() {
        try {
            TestDialogManager.setTestDialog(savedDialog ?: TestDialog.DEFAULT)
            VaultPasswordPrompt.ask = savedAsk
            VaultPasswordPrompt.askToEncrypt = savedAskToEncrypt
        } finally {
            super.tearDown()
        }
    }

    private fun event() = TestActionEvent.createTestEvent(
        SimpleDataContext.builder().add(CommonDataKeys.EDITOR, myFixture.editor).add(CommonDataKeys.PROJECT, project).build(),
    )

    private fun shown(action: AnAction): Boolean {
        val e = event()
        action.update(e)
        return e.presentation.isEnabledAndVisible
    }

    private val text: String get() = myFixture.editor.document.text

    private fun open(name: String, content: String) {
        myFixture.configureByText(name, content)
    }

    private val vault = AnsibleVaultCipher.encrypt("top: secret\n".toByteArray(), "pw")

    // The IDE the tests run in knows each of these as a language of its own.
    private val otherLanguages = listOf("pom.xml", "index.html", "all.json", "app.properties", "Main.java", "script.groovy")

    // ---------- where they show ----------

    fun `test decrypt shows, and works, in a file of any language that holds a vault`() {
        for (name in otherLanguages) {
            open(name, "<selection>$vault</selection>\n")
            assertTrue(name, shown(DecryptSelectionAction()))
            DecryptSelectionAction().actionPerformed(event())
            assertEquals(name, "top: secret\n\n", text)
        }
        assertEquals(emptyList<String>(), messages)
    }

    fun `test in a file of another language encrypt shows only for the whole file`() {
        for (name in otherLanguages) {
            open(name, "<selection>one two\n</selection>")
            assertTrue("$name, all of it", shown(EncryptSelectionAction()))
            open(name, "\n  <selection>one two</selection>\n\n")
            assertTrue("$name, all but the blank ends", shown(EncryptSelectionAction()))
            open(name, "<selection>one tw</selection>o\n")
            assertFalse("$name, all but one character", shown(EncryptSelectionAction()))
            open(name, "o<selection>ne two\n</selection>")
            assertFalse("$name, all but the first character", shown(EncryptSelectionAction()))
            open(name, "one two\n<caret>")
            assertFalse("$name, no selection", shown(EncryptSelectionAction()))
            open(name, "<selection>  \n</selection>")
            assertFalse("$name, nothing but spaces", shown(EncryptSelectionAction()))
        }
    }

    fun `test a whole file of another language encrypts and decrypts back`() {
        open("all.json", "<selection>{\"key\": \"value\"}\n</selection>")
        EncryptSelectionAction().actionPerformed(event())
        assertTrue(text, text.startsWith("\$ANSIBLE_VAULT;1.1;AES256\n"))
        myFixture.editor.selectionModel.setSelection(0, text.length)
        assertTrue(shown(DecryptSelectionAction()))
        DecryptSelectionAction().actionPerformed(event())
        assertEquals("{\"key\": \"value\"}\n", text)
        assertEquals(emptyList<String>(), messages)
    }

    fun `test decrypt doesn't show in a file of another language where the selection touches no vault`() {
        open("pom.xml", "<selection><a/></selection>\n$vault\n")
        assertFalse(shown(DecryptSelectionAction()))
        open("pom.xml", "$vault<caret>\n")
        assertFalse("no selection", shown(DecryptSelectionAction()))
    }

    fun `test in YAML and plain text encrypt still shows for part of the file`() {
        for (name in listOf("vars.yml", "notes.txt")) {
            open(name, "a: <selection>b</selection>\nc: d\n")
            assertTrue(name, shown(EncryptSelectionAction()))
        }
    }

    // ---------- content that isn't text ----------

    private fun assertDecryptRefused(why: String, name: String, content: String) {
        messages.clear()
        open(name, content)
        val before = text
        DecryptSelectionAction().actionPerformed(event())
        assertEquals("$why: the file stays as it was", before, text)
        assertEquals(why, listOf(VaultEditorOps.NOT_TEXT), messages)
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    fun `test a vault whose content isn't UTF-8 is refused, and stays`() {
        val notText = mapOf(
            "a ZIP file" to bytes(0x50, 0x4B, 0x03, 0x04, 0xFF, 0xFE, 0x00, 0xE9),
            "a binary file with no byte over 0x7F" to bytes(0x01, 0x0D, 0x0A, 0x00, 0x41),
            "Latin-1 text" to bytes(0x63, 0x61, 0x66, 0xE9, 0x0A),
            "a UTF-8 character cut short at the end" to bytes(0x61, 0xC3),
            "UTF-16" to bytes(0xFF, 0xFE, 0x61, 0x00),
        )
        for ((why, content) in notText) {
            val encrypted = AnsibleVaultCipher.encrypt(content, "pw")
            assertDecryptRefused(why, "keystore.txt", "<selection>$encrypted</selection>")
            assertDecryptRefused("$why, in a value", "vars.yml", "<selection>a: !vault |\n  ${encrypted.replace("\n", "\n  ")}</selection>\nb: 1\n")
        }
    }

    fun `test content that is UTF-8 opens, whatever its characters`() {
        val content = "caf" + 0xE9.toChar() + " " + String(Character.toChars(0x1F680)) + " " + 0xFFFD.toChar() + "\n"
        val encrypted = AnsibleVaultCipher.encrypt(content.toByteArray(), "pw")
        open("notes.txt", "<selection>$encrypted</selection>")
        DecryptSelectionAction().actionPerformed(event())
        assertEquals("a replacement character that was in the text isn't a sign of damage", content, text)
        assertEquals(emptyList<String>(), messages)
    }

    fun `test a vault of nothing opens to nothing`() {
        open("notes.txt", "<selection>${AnsibleVaultCipher.encrypt(ByteArray(0), "pw")}</selection>")
        DecryptSelectionAction().actionPerformed(event())
        assertEquals("", text)
        assertEquals(emptyList<String>(), messages)
    }

    // ---------- a file that already is a vault ----------

    private fun assertEncryptRefused(why: String, name: String, content: String) {
        messages.clear()
        asked = 0
        open(name, content)
        val before = text
        EncryptSelectionAction().actionPerformed(event())
        assertEquals("$why: the file stays as it was", before, text)
        assertEquals(why, listOf(VaultEditorOps.ALREADY_VAULT_FILE), messages)
        assertEquals("$why: refused before asking for a password", 0, asked)
    }

    fun `test a file that already is a vault isn't encrypted again`() {
        for (name in listOf("vars.yml", "notes.txt", "all.json")) {
            assertEncryptRefused("$name, all of it", name, "<selection>$vault</selection>")
            assertEncryptRefused("$name, with blank lines around", name, "<selection>\n$vault\n\n</selection>")
        }
        assertEncryptRefused("part of it, in YAML", "vars.yml", "${vault.take(40)}<selection>${vault.drop(40).take(10)}</selection>${vault.drop(50)}")
        assertEncryptRefused("part of it, in text", "notes.txt", "${vault.take(40)}<selection>${vault.drop(40).take(10)}</selection>${vault.drop(50)}")
        assertEncryptRefused("version 1.2", "notes.txt", "<selection>${AnsibleVaultCipher.encrypt("x".toByteArray(), "pw", vaultId = "dev")}</selection>")
        assertEncryptRefused("a version this plugin doesn't open", "notes.txt", "<selection>\$ANSIBLE_VAULT;9.9;AES256\n00\n</selection>")
    }

    fun `test a vault inside a text file isn't encrypted again either`() {
        assertEncryptRefused("only the vault", "notes.txt", "token: \n<selection>$vault</selection>\nend\n")
    }

    fun `test text that only names a vault is encrypted`() {
        open("notes.txt", "<selection>the header is \$ANSIBLE_VAULT;1.1;AES256\n</selection>")
        EncryptSelectionAction().actionPerformed(event())
        assertEquals(emptyList<String>(), messages)
        assertTrue(text, text.startsWith("\$ANSIBLE_VAULT;1.1;AES256\n"))
        open("vars.yml", "a: !vault |\n  ${vault.replace("\n", "\n  ")}\nb: <selection>s3cret</selection>\n")
        EncryptSelectionAction().actionPerformed(event())
        assertEquals("another value of a file with a vault in it", emptyList<String>(), messages)
        assertTrue(text, "\nb: !vault |\n" in text)
    }

    // ---------- the vault ID ----------

    fun `test the refusal of a vault ID says which characters this plugin doesn't take`() {
        assertEquals("This plugin doesn't accept a vault ID with spaces, control characters, ';', '@' or characters outside ASCII.", VaultPassword.BAD_VAULT_ID)
        try {
            AnsibleVaultCipher.encrypt("x".toByteArray(), "pw", vaultId = "a b")
            fail("accepted")
        } catch (e: AnsibleVaultCipher.VaultFormatException) {
            assertEquals("this plugin doesn't accept a vault ID with spaces, control characters, ';', '@' or characters outside ASCII", e.message)
        }
    }
}
