package dev.gaphunter.ansiblecompanion.vault

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * The two actions after the password prompt: cancelled, empty, wrong, and a block that is damaged. Nothing escapes as an
 * IDE error, the document only changes on success, and only a success counts toward the rating prompt.
 */
class VaultActionsPasswordTest : BasePlatformTestCase() {
    private val countKey = "dev.gaphunter.ansiblecompanion.review.hitCount"
    private val messages = mutableListOf<String>()
    private var savedDialog: TestDialog? = null
    private lateinit var savedAsk: (String) -> CharArray?
    private lateinit var savedAskToEncrypt: (String, String?) -> EncryptAnswer?
    private var savedCount: String? = null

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

    private fun answer(password: String?) {
        VaultPasswordPrompt.ask = { password?.toCharArray() }
        VaultPasswordPrompt.askToEncrypt = { _, _ -> password?.let { EncryptAnswer(it.toCharArray(), it.toCharArray(), "") } }
    }

    private fun hits() = PropertiesComponent.getInstance().getInt(countKey, 0)

    private fun event() = TestActionEvent.createTestEvent(
        SimpleDataContext.builder().add(CommonDataKeys.EDITOR, myFixture.editor).add(CommonDataKeys.PROJECT, project).build(),
    )

    private val vault = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), "right-pw")

    private fun openVault(block: String = vault) = myFixture.configureByText("vars.yml", "<selection>$block</selection>")

    fun `test cancelling the prompt changes nothing and counts nothing`() {
        answer(null)
        myFixture.configureByText("vars.yml", "a: <selection>s3cret</selection>\n")
        EncryptSelectionAction().actionPerformed(event())
        assertEquals("a: s3cret\n", myFixture.editor.document.text)
        openVault()
        DecryptSelectionAction().actionPerformed(event())
        assertEquals(vault, myFixture.editor.document.text)
        assertEquals(emptyList<String>(), messages)
        assertEquals(0, hits())
    }

    fun `test an empty password is refused by both actions before anything runs`() {
        answer("")
        myFixture.configureByText("vars.yml", "a: <selection>s3cret</selection>\n")
        EncryptSelectionAction().actionPerformed(event())
        assertEquals("a: s3cret\n", myFixture.editor.document.text)
        openVault()
        DecryptSelectionAction().actionPerformed(event())
        assertEquals(vault, myFixture.editor.document.text)
        assertEquals(listOf("Password cannot be empty.", "Password cannot be empty."), messages)
        assertEquals(0, hits())
    }

    fun `test five wrong passwords never count toward the rating prompt`() {
        answer("wrong-pw-123")
        repeat(5) {
            openVault()
            DecryptSelectionAction().actionPerformed(event())
            assertEquals(vault, myFixture.editor.document.text)
        }
        assertEquals(5, messages.size)
        assertFalse("the error repeats the password", messages.any { it.contains("wrong-pw-123") })
        assertEquals(0, hits())
    }

    fun `test a damaged block is an error message, never an IDE error`() {
        answer("right-pw")
        val lines = vault.lines()
        val damaged = listOf(
            "odd hex" to vault.dropLast(1),
            "not hex" to lines[0] + "\n" + lines[1].replaceRange(4, 6, "zz") + "\n" + lines.drop(2).joinToString("\n"),
            "half a block" to lines.take(lines.size / 2).joinToString("\n"),
            "header only" to lines[0],
        )
        for ((what, block) in damaged) {
            messages.clear()
            openVault(block)
            try {
                DecryptSelectionAction().actionPerformed(event())
            } catch (e: Exception) {
                fail("$what: ${e.javaClass.simpleName} escaped: ${e.message}")
            }
            assertEquals(what, block, myFixture.editor.document.text)
            assertEquals(what, 1, messages.size)
        }
        assertEquals(0, hits())
    }

    fun `test a success counts once per action`() {
        answer("right-pw")
        myFixture.configureByText("vars.yml", "a: <selection>s3cret</selection>\n")
        EncryptSelectionAction().actionPerformed(event())
        assertEquals(1, hits())
        openVault()
        DecryptSelectionAction().actionPerformed(event())
        assertEquals("db_password: s3cret", myFixture.editor.document.text)
        assertEquals(2, hits())
        assertEquals(emptyList<String>(), messages)
    }

    fun `test a vault with CRLF line breaks decrypts through the action as LF text`() {
        answer("right-pw")
        openVault(AnsibleVaultCipher.encrypt("user: admin\r\npass: hunter2\r\n".toByteArray(), "right-pw"))
        DecryptSelectionAction().actionPerformed(event())
        assertEquals("user: admin\npass: hunter2\n", myFixture.editor.document.text)
        assertEquals(emptyList<String>(), messages)
        assertEquals(1, hits())
    }

    fun `test text that can't be written into the file is a fixed message that never repeats the secret`() {
        answer("right-pw")
        openVault()
        myFixture.editor.document.setReadOnly(true)
        try {
            DecryptSelectionAction().actionPerformed(event())
        } catch (e: Throwable) {
            fail("${e.javaClass.simpleName} escaped")
        } finally {
            myFixture.editor.document.setReadOnly(false)
        }
        assertEquals(vault, myFixture.editor.document.text)
        assertEquals(1, messages.size)
        assertFalse(messages.single(), messages.single().contains("s3cret"))
        assertEquals(0, hits())
    }

    fun `test the typed password doesn't stay in memory after the action`() {
        val typed = "right-pw".toCharArray()
        VaultPasswordPrompt.ask = { typed }
        openVault()
        DecryptSelectionAction().actionPerformed(event())
        assertTrue(typed.all { it == '\u0000' })
        val typed2 = "right-pw".toCharArray()
        val confirmed2 = "right-pw".toCharArray()
        VaultPasswordPrompt.askToEncrypt = { _, _ -> EncryptAnswer(typed2, confirmed2, "") }
        myFixture.configureByText("vars.yml", "a: <selection>s3cret</selection>\n")
        EncryptSelectionAction().actionPerformed(event())
        assertTrue(typed2.all { it.code == 0 })
        assertTrue(confirmed2.all { it.code == 0 })
    }
}
