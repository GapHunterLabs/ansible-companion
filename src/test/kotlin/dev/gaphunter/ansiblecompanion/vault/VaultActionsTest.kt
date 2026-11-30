package dev.gaphunter.ansiblecompanion.vault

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

    fun `test both actions show only with a selection`() {
        open("db_password: <selection>s3cret</selection>\n")
        for (action in listOf(EncryptSelectionAction(), DecryptSelectionAction())) {
            val e = event()
            action.update(e)
            assertTrue(action.javaClass.simpleName, e.presentation.isEnabledAndVisible)
        }
        open("db_password: s3cret<caret>\n")
        for (action in listOf(EncryptSelectionAction(), DecryptSelectionAction())) {
            val e = event()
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
