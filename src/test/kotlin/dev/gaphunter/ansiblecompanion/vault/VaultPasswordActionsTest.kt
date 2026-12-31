package dev.gaphunter.ansiblecompanion.vault

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * The two actions with what the password prompts return: the password typed twice to encrypt, the spaces ansible-vault
 * strips, a vault ID kept from the block that was decrypted, and every array zeroed after use.
 */
class VaultPasswordActionsTest : BasePlatformTestCase() {
    private val countKey = "dev.gaphunter.ansiblecompanion.review.hitCount"
    private val messages = mutableListOf<String>()
    private var savedDialog: TestDialog? = null
    private lateinit var savedAsk: (String) -> CharArray?
    private lateinit var savedAskToEncrypt: (String, String?) -> EncryptAnswer?
    private var savedCount: String? = null
    private val offered = mutableListOf<String?>()

    override fun setUp() {
        super.setUp()
        savedDialog = TestDialogManager.setTestDialog { message -> messages += message; Messages.OK }
        savedAsk = VaultPasswordPrompt.ask
        savedAskToEncrypt = VaultPasswordPrompt.askToEncrypt
        savedCount = PropertiesComponent.getInstance().getValue(countKey)
        PropertiesComponent.getInstance().setValue(countKey, 0, 0)
    }

    override fun tearDown() {
        try {
            TestDialogManager.setTestDialog(savedDialog ?: TestDialog.DEFAULT)
            VaultPasswordPrompt.ask = savedAsk
            VaultPasswordPrompt.askToEncrypt = savedAskToEncrypt
            PropertiesComponent.getInstance().setValue(countKey, savedCount)
        } finally {
            super.tearDown()
        }
    }

    private fun hits() = PropertiesComponent.getInstance().getInt(countKey, 0)

    private fun event() = TestActionEvent.createTestEvent(
        SimpleDataContext.builder().add(CommonDataKeys.EDITOR, myFixture.editor).add(CommonDataKeys.PROJECT, project).build(),
    )

    private fun encryptWith(password: String, confirmation: String = password, vaultId: String = "") {
        VaultPasswordPrompt.askToEncrypt = { _, suggested ->
            offered += suggested
            EncryptAnswer(password.toCharArray(), confirmation.toCharArray(), vaultId)
        }
    }

    private fun decryptWith(password: String) {
        VaultPasswordPrompt.ask = { password.toCharArray() }
    }

    private fun text() = myFixture.editor.document.text

    /** The vault under `secret: !vault |`, without the indentation. */
    private fun vaultOf(text: String) = text.substringAfter("|\n").lines().joinToString("\n") { it.trim() }.trim()

    private fun encrypt() = EncryptSelectionAction().actionPerformed(event())

    private fun decrypt() = DecryptSelectionAction().actionPerformed(event())

    // The password typed twice

    fun `test two passwords that don't match are refused and the file is left alone`() {
        encryptWith("right-pw", "rihgt-pw")
        myFixture.configureByText("vars.yml", "secret: <selection>s3cret</selection>\n")
        encrypt()
        assertEquals("secret: s3cret\n", text())
        assertEquals(listOf(VaultPassword.MISMATCH), messages)
        assertEquals(0, hits())
    }

    fun `test a confirmation left empty is a mismatch, not an empty password`() {
        encryptWith("right-pw", "")
        myFixture.configureByText("vars.yml", "secret: <selection>s3cret</selection>\n")
        encrypt()
        assertEquals("secret: s3cret\n", text())
        assertEquals(listOf(VaultPassword.MISMATCH), messages)
    }

    fun `test a password of only spaces is empty when encrypting`() {
        encryptWith("   ")
        myFixture.configureByText("vars.yml", "secret: <selection>s3cret</selection>\n")
        encrypt()
        assertEquals("secret: s3cret\n", text())
        assertEquals(listOf(VaultPassword.EMPTY), messages)
    }

    // The spaces ansible-vault strips

    fun `test a password typed with spaces at its ends encrypts with the key ansible-vault uses`() {
        encryptWith("  right-pw\t")
        myFixture.configureByText("vars.yml", "secret: <selection>s3cret</selection>\n")
        encrypt()
        assertEquals(emptyList<String>(), messages)
        assertEquals("s3cret", String(AnsibleVaultCipher.decrypt(vaultOf(text()), "right-pw"), Charsets.UTF_8))
        assertEquals(1, hits())
    }

    fun `test a password typed with spaces at its ends decrypts a vault ansible-vault made`() {
        decryptWith(" right-pw ")
        val vault = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), "right-pw")
        myFixture.configureByText("vars.yml", "<selection>$vault</selection>")
        decrypt()
        assertEquals("db_password: s3cret", text())
        assertEquals(emptyList<String>(), messages)
        assertEquals(1, hits())
    }

    fun `test a vault an earlier version encrypted with the spaces still opens, and says ansible-vault can't`() {
        decryptWith("right-pw ")
        val vault = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), "right-pw ")
        myFixture.configureByText("vars.yml", "<selection>$vault</selection>")
        decrypt()
        assertEquals("db_password: s3cret", text())
        assertEquals(listOf(VaultPassword.OPENED_WITH_EDGE_SPACES), messages)
        assertEquals(1, hits())
    }

    fun `test a vault made with the spaces doesn't open without them`() {
        decryptWith("right-pw")
        val vault = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), "right-pw ")
        myFixture.configureByText("vars.yml", "<selection>$vault</selection>")
        decrypt()
        assertEquals(vault, text())
        assertEquals(1, messages.size)
        assertTrue(messages.single(), messages.single().contains("HMAC"))
        assertEquals(0, hits())
    }

    fun `test a vault made with a password of only spaces opens with it, and says ansible-vault can't`() {
        decryptWith("   ")
        val vault = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), "   ")
        myFixture.configureByText("vars.yml", "<selection>$vault</selection>")
        decrypt()
        assertEquals("db_password: s3cret", text())
        assertEquals(listOf(VaultPassword.OPENED_WITH_EDGE_SPACES), messages)
    }

    fun `test a wrong password with spaces is still a wrong password`() {
        decryptWith(" wrong-pw ")
        val vault = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), "right-pw")
        myFixture.configureByText("vars.yml", "<selection>$vault</selection>")
        decrypt()
        assertEquals(vault, text())
        assertEquals(1, messages.size)
        assertFalse(messages.single(), messages.single().contains("wrong-pw"))
    }

    // The vault ID

    fun `test a vault ID writes a version 1_2 vault`() {
        encryptWith("right-pw", vaultId = "dev")
        myFixture.configureByText("vars.yml", "secret: <selection>s3cret</selection>\n")
        encrypt()
        assertEquals(emptyList<String>(), messages)
        assertTrue(text(), text().startsWith("secret: !vault |\n  \$ANSIBLE_VAULT;1.2;AES256;dev\n"))
        assertEquals("s3cret", String(AnsibleVaultCipher.decrypt(vaultOf(text()), "right-pw"), Charsets.UTF_8))
    }

    fun `test a vault ID that can't go in the header is refused and the file is left alone`() {
        encryptWith("right-pw", vaultId = "my vault")
        myFixture.configureByText("vars.yml", "secret: <selection>s3cret</selection>\n")
        encrypt()
        assertEquals("secret: s3cret\n", text())
        assertEquals(listOf(VaultPassword.BAD_VAULT_ID), messages)
        assertEquals(0, hits())
    }

    fun `test the vault ID of a decrypted value is offered when it is encrypted again`() {
        val vault = AnsibleVaultCipher.encrypt("s3cret".toByteArray(), "right-pw", vaultId = "prod")
        myFixture.configureByText("vars.yml", "a: 1\nsecret: !vault |\n  " + vault.replace("\n", "\n  ") + "\n")
        myFixture.editor.selectionModel.setSelection(text().indexOf("secret"), text().trimEnd().length)
        decryptWith("right-pw")
        decrypt()
        assertEquals(emptyList<String>(), messages)
        assertEquals("a: 1\nsecret: 's3cret'\n", text())

        encryptWith("right-pw", vaultId = "prod")
        myFixture.editor.selectionModel.setSelection(text().indexOf("secret"), text().trimEnd().length)
        encrypt()
        assertEquals(listOf<String?>("prod"), offered)
        assertTrue(text(), text().startsWith("a: 1\nsecret: !vault |\n  \$ANSIBLE_VAULT;1.2;AES256;prod\n"))
    }

    fun `test a version 1_1 vault decrypted after a 1_2 one offers no vault ID`() {
        val v12 = AnsibleVaultCipher.encrypt("one".toByteArray(), "right-pw", vaultId = "prod")
        val v11 = AnsibleVaultCipher.encrypt("two".toByteArray(), "right-pw")
        decryptWith("right-pw")
        myFixture.configureByText("notes.txt", "<selection>$v12</selection>")
        decrypt()
        val document = myFixture.editor.document
        WriteCommandAction.runWriteCommandAction(project) { document.setText(v11) }
        myFixture.editor.selectionModel.setSelection(0, text().length)
        decrypt()
        assertEquals("two", text())
        encryptWith("right-pw")
        myFixture.editor.selectionModel.setSelection(0, text().length)
        encrypt()
        assertEquals(listOf<String?>(null), offered)
    }

    fun `test another file is never offered the vault ID`() {
        val v12 = AnsibleVaultCipher.encrypt("one".toByteArray(), "right-pw", vaultId = "prod")
        decryptWith("right-pw")
        myFixture.configureByText("first.txt", "<selection>$v12</selection>")
        decrypt()
        assertEquals("one", text())
        encryptWith("right-pw")
        myFixture.configureByText("second.txt", "<selection>two</selection>")
        encrypt()
        assertEquals(listOf<String?>(null), offered)
    }

    // Nothing left behind

    fun `test both arrays the encrypt prompt returns are zeroed, whatever happens`() {
        val cases = listOf(
            Triple("right-pw", "right-pw", "") to "secret: <selection>s3cret</selection>\n",
            Triple("right-pw", "rihgt-pw", "") to "secret: <selection>s3cret</selection>\n",
            Triple("right-pw", "right-pw", "a b") to "secret: <selection>s3cret</selection>\n",
            Triple("  ", "  ", "") to "secret: <selection>s3cret</selection>\n",
        )
        for ((answer, file) in cases) {
            val password = answer.first.toCharArray()
            val confirmation = answer.second.toCharArray()
            VaultPasswordPrompt.askToEncrypt = { _, _ -> EncryptAnswer(password, confirmation, answer.third) }
            myFixture.configureByText("vars.yml", file)
            encrypt()
            assertTrue(answer.toString(), password.all { it.code == 0 })
            assertTrue(answer.toString(), confirmation.all { it.code == 0 })
        }
    }

    fun `test the decrypt prompt's array is zeroed after a wrong password too`() {
        val typed = " wrong-pw ".toCharArray()
        VaultPasswordPrompt.ask = { typed }
        val vault = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), "right-pw")
        myFixture.configureByText("vars.yml", "<selection>$vault</selection>")
        decrypt()
        assertTrue(typed.all { it.code == 0 })
    }

    fun `test a password that isn't valid UTF-8 is refused by both actions and nothing escapes`() {
        val lone = charArrayOf('p', Char(0xD800), 'w')
        VaultPasswordPrompt.askToEncrypt = { _, _ -> EncryptAnswer(lone.copyOf(), lone.copyOf(), "") }
        VaultPasswordPrompt.ask = { lone.copyOf() }
        myFixture.configureByText("vars.yml", "secret: <selection>s3cret</selection>\n")
        encrypt()
        assertEquals("secret: s3cret\n", text())
        val vault = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), "right-pw")
        myFixture.configureByText("vars.yml", "<selection>$vault</selection>")
        decrypt()
        assertEquals(vault, text())
        assertEquals(listOf(VaultPassword.NOT_UTF8, VaultPassword.NOT_UTF8), messages)
        assertEquals(0, hits())
    }
}
