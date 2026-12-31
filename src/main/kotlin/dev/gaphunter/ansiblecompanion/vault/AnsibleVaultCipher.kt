package dev.gaphunter.ansiblecompanion.vault

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Ansible Vault encryption and decryption inside the editor, with the
 * password asked in a dialog.
 *
 * Reimplements the 1.1/AES256 format, and 1.2, which is the same with a
 * vault ID in the header, with javax.crypto (JDK, no new dependencies)
 * instead of shelling out to the `ansible-vault` CLI.
 * Decided this way because Ansible does NOT run on native Windows
 * (ansible-core fails to import `fcntl`/`os.get_blocking` outside POSIX)
 * and a good share of this plugin's real users will be on IntelliJ/
 * PyCharm on Windows precisely because of that.
 *
 * PBKDF2 is hand-reimplemented (RFC 2898) instead of using
 * javax.crypto.spec.PBEKeySpec: the JDK's implementation encodes the
 * password char[] with its own convention (not guaranteed UTF-8), which
 * breaks compatibility with non-ASCII passwords against the Python
 * `cryptography` library Ansible uses. Here the password goes in as
 * explicit UTF-8 bytes, byte-for-byte matching the reference.
 *
 * Verified against a real test vector taken from ansible/ansible's own
 * test suite (test/units/parsing/vault/test_vault.py): see
 * AnsibleVaultCipherTest.
 */
object AnsibleVaultCipher {
    private const val MAGIC = "\$ANSIBLE_VAULT"
    private const val CIPHER_NAME = "AES256"
    private const val VERSION_1_1 = "1.1"
    private const val VERSION_1_2 = "1.2"
    private const val DEFAULT_VAULT_ID = "default"
    private const val UNSUPPORTED = "not a supported vault: the header must be \$ANSIBLE_VAULT;1.1;AES256 or " +
        "\$ANSIBLE_VAULT;1.2;AES256;<vault id>"
    private const val BAD_VAULT_ID =
        "this plugin doesn't accept a vault ID with spaces, control characters, ';', '@' or characters outside ASCII"
    private const val PBKDF2_ITERATIONS = 10000
    private const val KEY_LEN = 32
    private const val IV_LEN = 16
    private const val HMAC_LEN = 32
    private const val LINE_WRAP = 80

    open class VaultFormatException(message: String) : Exception(message)

    /** The HMAC didn't match: the password is wrong, or the block was changed. */
    class WrongPassword : VaultFormatException("wrong password or corrupted vault (HMAC mismatch)")

    /** What a vault's first line says: its format version and, in a 1.2 block, its vault ID. */
    class Header(val version: String, val vaultId: String?)

    fun looksEncrypted(text: String): Boolean = text.trimStart().startsWith("\$ANSIBLE_VAULT;")

    /**
     * Reads the first line the way ansible-core does (`_parse_vaulttext_envelope`): split on `;`, each field stripped,
     * and a fourth field, when there is one, is the vault ID. Only 1.1 and 1.2 with AES256 are taken, the two formats
     * ansible-core writes. The message never repeats what the header holds.
     */
    fun header(vaultText: String): Header {
        val first = vaultText.trim().lineSequence().firstOrNull().orEmpty()
        val fields = first.split(';').map { it.trim() }
        if (fields.size < 3 || fields[0] != MAGIC || fields[1] !in setOf(VERSION_1_1, VERSION_1_2) || fields[2] != CIPHER_NAME) {
            throw VaultFormatException(UNSUPPORTED)
        }
        return Header(fields[1], fields.getOrNull(3)?.takeIf { it.isNotEmpty() })
    }

    /** A vault ID the header can hold and ansible-core reads back as it is: printable ASCII, without `;` or `@`. */
    fun isValidVaultId(vaultId: String): Boolean =
        vaultId.isNotEmpty() && vaultId.all { it.code in 0x21..0x7E && it != ';' && it != '@' }

    fun decrypt(vaultText: String, password: String): ByteArray = decrypt(vaultText, password.toByteArray(Charsets.UTF_8))

    fun encrypt(plaintext: ByteArray, password: String, salt: ByteArray = randomSalt(), vaultId: String? = null): String =
        encrypt(plaintext, password.toByteArray(Charsets.UTF_8), salt, vaultId)

    fun decrypt(vaultText: String, password: ByteArray): ByteArray {
        requirePassword(password)
        header(vaultText)
        val lines = vaultText.trim().lines()
        val outerHex = lines.drop(1).joinToString("") { it.trim() }
        val inner = String(hexDecode(outerHex), Charsets.US_ASCII)
        val parts = inner.split("\n")
        if (parts.size != 3) throw VaultFormatException("invalid vaulttext format")

        val salt = hexDecode(parts[0])
        val hmacExpected = hexDecode(parts[1])
        val ciphertext = hexDecode(parts[2])

        val derived = pbkdf2HmacSha256(password, salt, PBKDF2_ITERATIONS, KEY_LEN * 2 + IV_LEN)
        val key1 = derived.copyOfRange(0, KEY_LEN)
        val key2 = derived.copyOfRange(KEY_LEN, KEY_LEN * 2)
        val iv = derived.copyOfRange(KEY_LEN * 2, KEY_LEN * 2 + IV_LEN)

        val hmacActual = hmacSha256(key2, ciphertext)
        if (!hmacActual.contentEquals(hmacExpected)) throw WrongPassword()

        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key1, "AES"), IvParameterSpec(iv))
        return unpadPkcs7(cipher.doFinal(ciphertext))
    }

    /**
     * Writes 1.2 with [vaultId] in the header, or 1.1 when there is none or it is `default`, as ansible-core's
     * `format_vaulttext_envelope` does. A vault ID that can't go in the header is refused before anything is derived.
     */
    fun encrypt(plaintext: ByteArray, password: ByteArray, salt: ByteArray = randomSalt(), vaultId: String? = null): String {
        val label = vaultId?.takeIf { it.isNotEmpty() && it != DEFAULT_VAULT_ID }
        if (label != null && !isValidVaultId(label)) throw VaultFormatException(BAD_VAULT_ID)
        val header = if (label == null) "$MAGIC;$VERSION_1_1;$CIPHER_NAME" else "$MAGIC;$VERSION_1_2;$CIPHER_NAME;$label"
        requirePassword(password)
        val derived = pbkdf2HmacSha256(password, salt, PBKDF2_ITERATIONS, KEY_LEN * 2 + IV_LEN)
        val key1 = derived.copyOfRange(0, KEY_LEN)
        val key2 = derived.copyOfRange(KEY_LEN, KEY_LEN * 2)
        val iv = derived.copyOfRange(KEY_LEN * 2, KEY_LEN * 2 + IV_LEN)

        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key1, "AES"), IvParameterSpec(iv))
        val ciphertext = cipher.doFinal(padPkcs7(plaintext))
        val hmac = hmacSha256(key2, ciphertext)

        val inner = hexEncode(salt) + "\n" + hexEncode(hmac) + "\n" + hexEncode(ciphertext)
        val outerHex = hexEncode(inner.toByteArray(Charsets.US_ASCII))
        return header + "\n" + outerHex.chunked(LINE_WRAP).joinToString("\n")
    }

    // -- primitives ----------------------------------------------------------

    private fun pbkdf2HmacSha256(password: ByteArray, salt: ByteArray, iterations: Int, keyLenBytes: Int): ByteArray {
        val numBlocks = (keyLenBytes + HMAC_LEN - 1) / HMAC_LEN
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val result = ByteArray(numBlocks * HMAC_LEN)

        for (blockIndex in 1..numBlocks) {
            mac.reset()
            mac.update(salt)
            mac.update(intToBytesBE(blockIndex))
            var u = mac.doFinal()
            val t = u.copyOf()
            for (i in 2..iterations) {
                u = mac.doFinal(u)
                for (j in t.indices) t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
            }
            System.arraycopy(t, 0, result, (blockIndex - 1) * HMAC_LEN, HMAC_LEN)
        }
        return result.copyOf(keyLenBytes)
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun intToBytesBE(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte()
    )

    private fun padPkcs7(data: ByteArray, blockSize: Int = 16): ByteArray {
        val padLen = blockSize - (data.size % blockSize)
        return data + ByteArray(padLen) { padLen.toByte() }
    }

    private fun unpadPkcs7(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        val padLen = data.last().toInt() and 0xFF
        if (padLen <= 0 || padLen > data.size) throw VaultFormatException("invalid padding")
        return data.copyOfRange(0, data.size - padLen)
    }

    /** Ansible refuses an empty vault password, and an empty HMAC key can't be built: say so before deriving. */
    private fun requirePassword(password: ByteArray) {
        if (password.isEmpty()) throw VaultFormatException("the vault password is empty")
    }

    /** Vault data is hex all the way down: anything else means a block cut short or edited by hand. */
    private fun hexDecode(s: String): ByteArray {
        val clean = s.trim()
        if (clean.length % 2 != 0) throw VaultFormatException("the vault block is cut short or damaged (odd number of hex digits)")
        return ByteArray(clean.length / 2) { i ->
            val high = Character.digit(clean[i * 2], 16)
            val low = Character.digit(clean[i * 2 + 1], 16)
            if (high < 0 || low < 0) throw VaultFormatException("the vault block contains characters that aren't hex digits")
            ((high shl 4) + low).toByte()
        }
    }

    private fun hexEncode(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun randomSalt(): ByteArray {
        val salt = ByteArray(32)
        SecureRandom().nextBytes(salt)
        return salt
    }
}
