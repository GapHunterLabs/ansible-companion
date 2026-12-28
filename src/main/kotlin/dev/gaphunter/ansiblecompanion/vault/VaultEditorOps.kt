package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil

/**
 * "Apply the change to the document" logic kept separate from the
 * AnAction/dialog on purpose -> enables a real platform test
 * (VaultEditorOpsTest, via CodeInsightTestFixture) without needing to
 * intercept a modal Swing dialog in a headless environment.
 */
object VaultEditorOps {

    fun encryptSelection(project: Project?, editor: Editor, password: String) {
        val model = editor.selectionModel
        val selected = model.selectedText ?: return
        val vaultText = AnsibleVaultCipher.encrypt(selected.toByteArray(Charsets.UTF_8), password)
        val start = model.selectionStart
        val end = model.selectionEnd
        WriteCommandAction.runWriteCommandAction(project) {
            editor.document.replaceString(start, end, vaultText)
        }
    }

    fun decryptSelection(project: Project?, editor: Editor, password: String) {
        val model = editor.selectionModel
        val selected = model.selectedText ?: return
        val plaintext = AnsibleVaultCipher.decrypt(selected, password)
        val start = model.selectionStart
        val end = model.selectionEnd
        // A vault made outside the IDE from a file with Windows line breaks holds CR characters, and an
        // IntelliJ document only takes LF: inserting them as they are fails with an error whose message
        // quotes the characters around the first CR, that is, part of the secret.
        val text = StringUtil.convertLineSeparators(String(plaintext, Charsets.UTF_8))
        WriteCommandAction.runWriteCommandAction(project) {
            editor.document.replaceString(start, end, text)
        }
    }
}
