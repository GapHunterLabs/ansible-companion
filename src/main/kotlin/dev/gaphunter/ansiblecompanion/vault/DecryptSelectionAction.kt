package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.Messages
import dev.gaphunter.ansiblecompanion.review.ReviewPrompt

class DecryptSelectionAction : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        // Worked out before the password prompt: a selection that isn't a vault never costs a password.
        val plan = try {
            VaultEditorOps.planDecrypt(e.project, editor)
        } catch (ex: VaultEditorOps.Refused) {
            Messages.showWarningDialog(ex.message ?: VaultEditorOps.SELECT_VAULT, "Ansible Vault")
            return
        }

        val password = VaultPasswordPrompt.ask("Decrypt Ansible Vault") ?: return
        try {
            if (password.isEmpty()) {
                Messages.showWarningDialog(VaultPassword.EMPTY, "Ansible Vault")
                return
            }
            val openedOnlyWithEdgeSpaces = VaultEditorOps.decrypt(e.project, editor, plan, password)
            // Real successful decrypt only -- never the catch branches below
            // (wrong password / corrupted vault text).
            ReviewPrompt.recordHit(e.project)
            if (openedOnlyWithEdgeSpaces) Messages.showWarningDialog(VaultPassword.OPENED_WITH_EDGE_SPACES, "Ansible Vault")
        } catch (ex: AnsibleVaultCipher.VaultFormatException) {
            Messages.showErrorDialog(ex.message ?: "could not decrypt", "Ansible Vault")
        } catch (ex: VaultEditorOps.Refused) {
            Messages.showWarningDialog(ex.message ?: VaultEditorOps.FILE_CHANGED, "Ansible Vault")
        } catch (ex: Exception) {
            if (ex is ControlFlowException) throw ex
            couldNotInsert(ex)
        } catch (ex: AssertionError) {
            couldNotInsert(ex)
        } finally {
            password.fill(Char(0))
        }
    }

    // Anything else went wrong after the text was decrypted. The platform's own messages may quote the text they were
    // given, that is, the secret, so neither the dialog nor the log repeats them: only the kind of error is logged.
    private fun couldNotInsert(ex: Throwable) {
        LOG.warn("Decrypted text not inserted: ${ex.javaClass.name}")
        Messages.showErrorDialog("The decrypted text couldn't be written into the file. The file is unchanged.", "Ansible Vault")
    }

    private companion object {
        val LOG = logger<DecryptSelectionAction>()
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && editor.selectionModel.hasSelection() &&
            VaultEditorOps.isVaultFile(editor) && VaultEditorOps.touchesVault(editor)
    }
}
