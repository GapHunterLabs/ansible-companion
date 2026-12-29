package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.ui.Messages
import dev.gaphunter.ansiblecompanion.review.ReviewPrompt

class EncryptSelectionAction : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        // Worked out before the password prompt: a selection that can't be encrypted never costs a password.
        val plan = try {
            VaultEditorOps.planEncrypt(e.project, editor)
        } catch (ex: VaultEditorOps.Refused) {
            Messages.showWarningDialog(ex.message ?: VaultEditorOps.SELECT_TEXT, "Ansible Vault")
            return
        }

        val answer = VaultPasswordPrompt.askToEncrypt("Encrypt as Ansible Vault", null) ?: return
        val password = String(answer.password)
        answer.password.fill('\u0000')
        if (password.isEmpty()) {
            Messages.showWarningDialog("Password cannot be empty.", "Ansible Vault")
            return
        }

        try {
            VaultEditorOps.encrypt(e.project, editor, plan, password.toByteArray(Charsets.UTF_8), null)
        } catch (ex: VaultEditorOps.Refused) {
            Messages.showWarningDialog(ex.message ?: VaultEditorOps.FILE_CHANGED, "Ansible Vault")
            return
        }
        // No exception means the encryption actually ran and the document
        // was rewritten -- a real, successful use of the plugin's core action.
        ReviewPrompt.recordHit(e.project)
    }

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && editor.selectionModel.hasSelection()
    }
}
