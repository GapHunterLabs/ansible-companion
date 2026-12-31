package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextField
import java.awt.GridLayout
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Never saves or caches the password between calls: every encrypt or decrypt asks for it again.
 *
 * The actions keep the password as a char array until it becomes UTF-8 bytes, and zero both once they are done. That
 * shortens how long a copy stays in memory, but doesn't remove every copy: the password field keeps its own text until
 * the dialog is garbage collected, and the JDK's crypto classes copy the key they are given.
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
 * The encrypt dialog: the password twice, as ansible-vault asks for it, and an optional vault ID, written as a 1.2
 * header the way `--encrypt-vault-id` does. It shows the same problems the action checks again after it closes.
 */
class VaultEncryptDialog(title: String, vaultId: String?) : DialogWrapper(true) {
    private val password = JBPasswordField()
    private val confirmation = JBPasswordField()
    private val vaultIdField = JBTextField(vaultId.orEmpty())

    init {
        this.title = title
        init()
        initValidation()
    }

    override fun createCenterPanel(): JComponent {
        val panel = JPanel(GridLayout(6, 1, 0, 6))
        panel.add(JBLabel("Vault password:"))
        panel.add(password)
        panel.add(JBLabel("Confirm the password:"))
        panel.add(confirmation)
        panel.add(JBLabel("Vault ID (optional, as --vault-id):"))
        panel.add(vaultIdField)
        return panel
    }

    override fun getPreferredFocusedComponent(): JComponent = password

    override fun doValidate(): ValidationInfo? {
        val first = password.password
        val second = confirmation.password
        try {
            // An empty field is only shown as a problem once something was typed, so the dialog doesn't open on an error.
            if (first.isEmpty() && second.isEmpty()) return null
            val problem = VaultPassword.encryptProblem(first, second, vaultIdField.text)
            if (problem != null) {
                val component = if (problem == VaultPassword.BAD_VAULT_ID) vaultIdField else confirmation
                return ValidationInfo(problem, component)
            }
            if (VaultPassword.hasEdgeSpaces(first)) return ValidationInfo(VaultPassword.EDGE_SPACES, password).asWarning().withOKEnabled()
            return null
        } finally {
            first.fill(Char(0))
            second.fill(Char(0))
        }
    }

    fun answer(): EncryptAnswer = EncryptAnswer(password.password, confirmation.password, vaultIdField.text)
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
    var askToEncrypt: (title: String, vaultId: String?) -> EncryptAnswer? = { title, vaultId ->
        val dialog = VaultEncryptDialog(title, vaultId)
        if (dialog.showAndGet()) dialog.answer() else null
    }
}

/** What the encrypt dialog returns. The actions zero both arrays once they are done with them. */
class EncryptAnswer(val password: CharArray, val confirmation: CharArray, val vaultId: String)
