package dev.gaphunter.ansiblecompanion.vault

import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The vault password as ansible-vault reads it, and the checks on what the encrypt dialog returns.
 *
 * ansible-vault applies Python's `bytes.strip()` to a typed password, when it encrypts and when it decrypts
 * (`PromptVaultSecret` in `lib/ansible/parsing/vault/__init__.py`), and to the one it reads from a password file. That
 * drops the six ASCII whitespace characters at either end and nothing else. A character of UTF-8 longer than one byte
 * never holds one of those bytes, so stripping the characters before encoding gives the same bytes.
 *
 * The password stays a char array until it becomes UTF-8 bytes, and [withUtf8] zeroes those bytes afterwards.
 */
internal object VaultPassword {
    const val EMPTY = "Password cannot be empty."
    const val MISMATCH = "The two passwords don't match."
    const val NOT_UTF8 = "The password has a character that can't be written as UTF-8."
    const val EDGE_SPACES = "Spaces at either end of the password are dropped, as ansible-vault drops them."
    const val BAD_VAULT_ID =
        "This plugin doesn't accept a vault ID with spaces, control characters, ';', '@' or characters outside ASCII."
    const val OPENED_WITH_EDGE_SPACES = "This vault was encrypted with spaces at either end of its password. " +
        "ansible-vault drops those spaces, so it can't open this vault: encrypt the text again to fix that."

    private const val DEFAULT_VAULT_ID = "default"

    /** One of the six characters Python's `bytes.strip()` removes: space, tab, LF, CR, vertical tab and form feed. */
    fun isStripped(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c.code == 0x0B || c.code == 0x0C

    /** [chars] without what ansible-vault strips from either end, as a new array: the caller zeroes both. */
    fun strip(chars: CharArray): CharArray {
        var start = 0
        var end = chars.size
        while (start < end && isStripped(chars[start])) start++
        while (end > start && isStripped(chars[end - 1])) end--
        return chars.copyOfRange(start, end)
    }

    fun hasEdgeSpaces(chars: CharArray): Boolean = chars.isNotEmpty() && (isStripped(chars.first()) || isStripped(chars.last()))

    /**
     * Runs [block] with [chars] as UTF-8 bytes, and zeroes them when it returns or throws. A lone surrogate has no
     * UTF-8 form: it is refused before [block] runs, where `String.toByteArray` would have put a `?` in its place.
     */
    fun <T> withUtf8(chars: CharArray, block: (ByteArray) -> T): T {
        val encoder = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val buffer = try {
            encoder.encode(CharBuffer.wrap(chars))
        } catch (e: CharacterCodingException) {
            throw VaultEditorOps.Refused(NOT_UTF8)
        }
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        if (buffer.hasArray()) buffer.array().fill(0)
        try {
            return block(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    /**
     * What is wrong with the encrypt dialog's answer, or null. Checked in this order: an empty password, two passwords
     * that differ once stripped (ansible-vault compares them stripped), and a vault ID this plugin doesn't accept.
     */
    fun encryptProblem(password: CharArray, confirmation: CharArray, vaultId: String): String? {
        val first = strip(password)
        val second = strip(confirmation)
        try {
            if (first.isEmpty()) return EMPTY
            if (!first.contentEquals(second)) return MISMATCH
        } finally {
            first.fill(Char(0))
            second.fill(Char(0))
        }
        val label = label(vaultId) ?: return null
        return if (AnsibleVaultCipher.isValidVaultId(label)) null else BAD_VAULT_ID
    }

    /** The vault ID to write in the header: none when it is blank or `default`, which ansible-vault writes as 1.1. */
    fun label(vaultId: String): String? {
        val trimmed = vaultId.trim { isStripped(it) }
        return trimmed.takeIf { it.isNotEmpty() && it != DEFAULT_VAULT_ID }
    }
}
