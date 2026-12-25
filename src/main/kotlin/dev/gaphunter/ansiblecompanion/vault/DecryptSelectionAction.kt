package dev.gaphunter.ansiblecompanion.vault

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
        val selected = editor.selectionModel.selectedText
        if (selected.isNullOrEmpty() || !AnsibleVaultCipher.looksEncrypted(selected)) {
            Messages.showWarningDialog(
                "Select a full block starting with \$ANSIBLE_VAULT;1.1;AES256.",
                "Ansible Vault"
            )
            return
        }

        val chars = VaultPasswordPrompt.ask("Decrypt Ansible Vault") ?: return
        val password = String(chars)
        chars.fill('\u0000')
        if (password.isEmpty()) {
            Messages.showWarningDialog("Password cannot be empty.", "Ansible Vault")
            return
        }

        try {
            VaultEditorOps.decryptSelection(e.project, editor, password)
            // Real successful decrypt only -- never the catch branch below
            // (wrong password / corrupted vault text).
            ReviewPrompt.recordHit(e.project)
        } catch (ex: AnsibleVaultCipher.VaultFormatException) {
            Messages.showErrorDialog(ex.message ?: "could not decrypt", "Ansible Vault")
        } catch (ex: Exception) {
            if (ex is ControlFlowException) throw ex
            couldNotInsert(ex)
        } catch (ex: AssertionError) {
            couldNotInsert(ex)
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

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && editor.selectionModel.hasSelection()
    }
}
