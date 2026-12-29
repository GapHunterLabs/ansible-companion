package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * The two editor actions before the password dialog: when they show, and what they say when the selection can't be used.
 * The password dialog itself is modal and isn't driven here; VaultEditorOpsTest covers what happens after it.
 */
class VaultActionsTest : BasePlatformTestCase() {
    private val messages = mutableListOf<String>()
    private var saved: TestDialog? = null

    override fun setUp() {
        super.setUp()
        saved = TestDialogManager.setTestDialog { message -> messages += message; Messages.OK }
    }

    override fun tearDown() {
        try {
            TestDialogManager.setTestDialog(saved ?: TestDialog.DEFAULT)
        } finally {
            super.tearDown()
        }
    }

    private fun event() = TestActionEvent.createTestEvent(
        SimpleDataContext.builder().add(CommonDataKeys.EDITOR, myFixture.editor).add(CommonDataKeys.PROJECT, project).build(),
    )

    private fun open(text: String) {
        myFixture.configureByText("vars.yml", text)
    }

    private fun shown(action: AnAction): Boolean {
        val e = event()
        action.update(e)
        return e.presentation.isEnabledAndVisible
    }

    private val vault = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), "right-pw")

    fun `test both actions show only with a selection`() {
        open("db_password: <selection>s3cret</selection>\n")
        assertTrue(shown(EncryptSelectionAction()))
        open("<selection>$vault</selection>")
        assertTrue(shown(DecryptSelectionAction()))
        open("db_password: s3cret<caret>\n")
        assertFalse(shown(EncryptSelectionAction()))
        open("$vault<caret>")
        assertFalse(shown(DecryptSelectionAction()))
    }

    fun `test both actions say how their state is worked out off the UI thread`() {
        assertEquals(ActionUpdateThread.BGT, EncryptSelectionAction().actionUpdateThread)
        assertEquals(ActionUpdateThread.BGT, DecryptSelectionAction().actionUpdateThread)
    }

    fun `test decrypt shows only where the selection touches a vault`() {
        open("db_password: <selection>s3cret</selection>\n")
        assertFalse(shown(DecryptSelectionAction()))
        val indented = vault.replace("\n", "\n  ")
        open("a: 1\n<selection>secret</selection>: !vault |\n  $indented\nb: 2\n")
        assertTrue("the key of a !vault value", shown(DecryptSelectionAction()))
        open("a: 1\nsecret: !vault |\n  <selection>${indented.substring(0, 20)}</selection>${indented.substring(20)}\nb: 2\n")
        assertTrue("part of the vault's header", shown(DecryptSelectionAction()))
        open("<selection>a: 1</selection>\nsecret: !vault |\n  $indented\n")
        assertFalse("a line next to the vault", shown(DecryptSelectionAction()))
    }

    fun `test both actions show in YAML and plain text files`() {
        for (name in listOf("vars.yml", "vars.yaml", "notes.txt")) {
            myFixture.configureByText(name, "<selection>$vault</selection>")
            assertTrue(name, shown(EncryptSelectionAction()))
            assertTrue(name, shown(DecryptSelectionAction()))
        }
    }

    fun `test neither action shows in a file of another language`() {
        for (name in listOf("pom.xml", "index.html")) {
            myFixture.configureByText(name, "<selection>$vault</selection>")
            assertFalse(name, shown(EncryptSelectionAction()))
            assertFalse(name, shown(DecryptSelectionAction()))
        }
    }

    fun `test neither action shows without an editor`() {
        val e = TestActionEvent.createTestEvent(SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build())
        for (action in listOf(EncryptSelectionAction(), DecryptSelectionAction())) {
            action.update(e)
            assertFalse(action.javaClass.simpleName, e.presentation.isEnabledAndVisible)
        }
    }

    fun `test decrypting text that isn't a vault says so and changes nothing`() {
        open("db_password: <selection>s3cret</selection>\n")
        DecryptSelectionAction().actionPerformed(event())
        assertEquals(1, messages.size)
        assertTrue(messages.single(), messages.single().contains("\$ANSIBLE_VAULT"))
        assertEquals("db_password: s3cret\n", myFixture.editor.document.text)
    }

    fun `test the warning never repeats the selected secret`() {
        open("api_token: <selection>tok-9f8e7d6c5b4a</selection>\n")
        DecryptSelectionAction().actionPerformed(event())
        assertFalse(messages.joinToString(), messages.any { it.contains("tok-9f8e7d6c5b4a") })
    }

    fun `test a whitespace-only selection is refused before asking for a password`() {
        open("a:<selection>   </selection>b\n")
        DecryptSelectionAction().actionPerformed(event())
        assertEquals(1, messages.size)
        assertEquals("a:   b\n", myFixture.editor.document.text)
    }
}
