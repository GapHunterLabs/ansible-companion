package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.actionSystem.ActionUpdateThread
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

        val answer = VaultPasswordPrompt.askToEncrypt("Encrypt as Ansible Vault", VaultEditorOps.rememberedVaultId(editor)) ?: return
        val password = VaultPassword.strip(answer.password)
        try {
            val problem = VaultPassword.encryptProblem(answer.password, answer.confirmation, answer.vaultId)
            if (problem != null) {
                Messages.showWarningDialog(problem, "Ansible Vault")
                return
            }
            VaultPassword.withUtf8(password) { bytes ->
                VaultEditorOps.encrypt(e.project, editor, plan, bytes, VaultPassword.label(answer.vaultId))
            }
        } catch (ex: VaultEditorOps.Refused) {
            Messages.showWarningDialog(ex.message ?: VaultEditorOps.FILE_CHANGED, "Ansible Vault")
            return
        } finally {
            password.fill(Char(0))
            answer.password.fill(Char(0))
            answer.confirmation.fill(Char(0))
        }
        // No exception means the encryption actually ran and the document
        // was rewritten -- a real, successful use of the plugin's core action.
        ReviewPrompt.recordHit(e.project)
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && editor.selectionModel.hasSelection() &&
            VaultEditorOps.isVaultFile(editor)
    }
}
