package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import java.awt.GridLayout
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Never saves or caches the password between calls — every encrypt/
 * decrypt asks for it again. More friction, zero risk of leaving a
 * secret in memory longer than necessary.
 */
class VaultPasswordDialog(title: String) : DialogWrapper(true) {
    private val field = JBPasswordField()

    init {
        this.title = title
        init()
    }

    override fun createCenterPanel(): JComponent {
        val panel = JPanel(GridLayout(2, 1, 0, 6))
        panel.add(JBLabel("Vault password:"))
        panel.add(field)
        return panel
    }

    override fun getPreferredFocusedComponent(): JComponent = field

    fun password(): CharArray = field.password
}

/**
 * How the actions ask for the password: the dialog, or `null` when it is cancelled. Replaceable in tests, where a
 * modal dialog can't be driven.
 */
object VaultPasswordPrompt {
    /** The password to decrypt with. */
    @Volatile
    var ask: (title: String) -> CharArray? = { title ->
        val dialog = VaultPasswordDialog(title)
        if (dialog.showAndGet()) dialog.password() else null
    }

    /** The password to encrypt with, typed twice, and the vault ID, offered as [vaultId]. */
    @Volatile
    var askToEncrypt: (title: String, vaultId: String?) -> EncryptAnswer? = { title, _ ->
        val dialog = VaultPasswordDialog(title)
        if (dialog.showAndGet()) dialog.password().let { EncryptAnswer(it, it.copyOf(), "") } else null
    }
}

/** What the encrypt dialog returns. The actions zero both arrays once they are done with them. */
class EncryptAnswer(val password: CharArray, val confirmation: CharArray, val vaultId: String)
