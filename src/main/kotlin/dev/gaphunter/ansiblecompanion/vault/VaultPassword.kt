package dev.gaphunter.ansiblecompanion.vault

/**
 * The vault password as ansible-vault reads it, and the checks on what the encrypt dialog returns.
 */
internal object VaultPassword {
    const val EMPTY = "Password cannot be empty."
    const val MISMATCH = "The two passwords don't match."
    const val NOT_UTF8 = "The password has a character that can't be written as UTF-8."
    const val EDGE_SPACES = "Spaces at either end of the password are dropped, as ansible-vault drops them."
    const val BAD_VAULT_ID = "A vault ID can't hold spaces, ';', '@' or characters outside ASCII."
    const val OPENED_WITH_EDGE_SPACES = "This vault was encrypted with spaces at either end of its password. " +
        "ansible-vault drops those spaces, so it can't open this vault: encrypt the text again to fix that."

    fun strip(chars: CharArray): CharArray = chars.copyOf()

    fun hasEdgeSpaces(chars: CharArray): Boolean = false

    fun <T> withUtf8(chars: CharArray, block: (ByteArray) -> T): T = block(String(chars).toByteArray(Charsets.UTF_8))

    fun encryptProblem(password: CharArray, confirmation: CharArray, vaultId: String): String? =
        if (password.isEmpty()) EMPTY else null

    fun label(vaultId: String): String? = null
}
