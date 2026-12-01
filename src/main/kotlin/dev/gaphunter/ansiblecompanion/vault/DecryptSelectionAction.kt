package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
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
        }
    }

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && editor.selectionModel.hasSelection()
    }
}
