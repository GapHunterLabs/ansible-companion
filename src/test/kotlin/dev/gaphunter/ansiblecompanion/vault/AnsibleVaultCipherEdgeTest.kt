package dev.gaphunter.ansiblecompanion.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The vault cipher with the input a person actually selects: pasted blocks cut short, CRLF, indentation from a YAML
 * value, other vault versions, an empty password, tampered text. Every bad input has to end in VaultFormatException,
 * the only exception DecryptSelectionAction turns into a message; anything else reaches the IDE as an internal error.
 */
class AnsibleVaultCipherEdgeTest {
    private val password = "correct horse"

    private fun failsCleanly(what: String, vault: String, pw: String = password) {
        try {
            AnsibleVaultCipher.decrypt(vault, pw)
            fail("$what: decrypted without an error")
        } catch (e: AnsibleVaultCipher.VaultFormatException) {
            assertFalse("$what: the message repeats the password", pw.isNotEmpty() && e.message.orEmpty().contains(pw))
        } catch (e: Exception) {
            fail("$what: ${e.javaClass.simpleName} instead of VaultFormatException: ${e.message}")
        }
    }

    private val valid = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), password)

    @Test
    fun roundTripsTheEdgesOfThePlaintext() {
        for (text in listOf("", "x", "a".repeat(15), "a".repeat(16), "a".repeat(17), "línea\ncon ñ y 🚀", "\u0000\u0001", "  spaced  ")) {
            val vault = AnsibleVaultCipher.encrypt(text.toByteArray(Charsets.UTF_8), password)
            assertEquals(text, String(AnsibleVaultCipher.decrypt(vault, password), Charsets.UTF_8))
        }
    }

    @Test
    fun aNonAsciiPasswordRoundTrips() {
        val vault = AnsibleVaultCipher.encrypt("x".toByteArray(), "contraseña-ü-密码")
        assertEquals("x", String(AnsibleVaultCipher.decrypt(vault, "contraseña-ü-密码")))
        failsCleanly("same letters without accents", vault, "contrasena-u-密码")
    }

    @Test
    fun twoEncryptionsOfTheSameTextDiffer() {
        assertNotEquals(AnsibleVaultCipher.encrypt("x".toByteArray(), password), AnsibleVaultCipher.encrypt("x".toByteArray(), password))
    }

    @Test
    fun crlfAndIndentationFromAYamlValueStillDecrypt() {
        val crlf = valid.replace("\n", "\r\n")
        assertEquals("db_password: s3cret", String(AnsibleVaultCipher.decrypt(crlf, password)))
        val indented = valid.lines().joinToString("\n") { "          $it" }
        assertTrue(AnsibleVaultCipher.looksEncrypted(indented))
        assertEquals("db_password: s3cret", String(AnsibleVaultCipher.decrypt(indented, password)))
    }

    @Test
    fun aBlockCutShortOrMangledFailsCleanly() {
        val body = valid.lines().drop(1).joinToString("")
        failsCleanly("only the header", "\$ANSIBLE_VAULT;1.1;AES256")
        failsCleanly("odd number of hex digits", "\$ANSIBLE_VAULT;1.1;AES256\n${body.dropLast(1)}")
        failsCleanly("last line missing", valid.lines().dropLast(1).joinToString("\n"))
        failsCleanly("not hex", "\$ANSIBLE_VAULT;1.1;AES256\n" + "zz".repeat(40))
        failsCleanly("one digit changed", valid.replaceRange(valid.length - 3, valid.length - 2, if (valid[valid.length - 3] == 'a') "b" else "a"))
        failsCleanly("empty text", "")
        failsCleanly("plain text", "db_password: s3cret")
    }

    @Test
    fun aWrongOrEmptyPasswordFailsCleanly() {
        failsCleanly("wrong password", valid, "Xq7-not-it")
        failsCleanly("empty password", valid, "")
    }

    /** Ansible writes 1.2 when a vault id is used, with the same cipher: the block opens. AnsibleVaultFormat12Test has the rest. */
    @Test
    fun aVaultIdBlockDecrypts() {
        val v12 = valid.replaceFirst("\$ANSIBLE_VAULT;1.1;AES256", "\$ANSIBLE_VAULT;1.2;AES256;dev")
        assertTrue(AnsibleVaultCipher.looksEncrypted(v12))
        assertArrayEquals(AnsibleVaultCipher.decrypt(valid, password), AnsibleVaultCipher.decrypt(v12, password))
    }

    @Test
    fun encryptingWithAnEmptyPasswordIsRefused() {
        try {
            AnsibleVaultCipher.encrypt("x".toByteArray(), "")
            fail("encrypted with an empty password")
        } catch (e: AnsibleVaultCipher.VaultFormatException) {
            // the action blocks it first; the cipher refuses too
        } catch (e: Exception) {
            fail("${e.javaClass.simpleName} instead of VaultFormatException: ${e.message}")
        }
    }

    @Test
    fun theOutputIsTheAnsibleLayout() {
        val lines = valid.lines()
        assertEquals("\$ANSIBLE_VAULT;1.1;AES256", lines.first())
        assertTrue(lines.drop(1).all { it.length <= 80 && it.matches(Regex("[0-9a-f]+")) })
    }

    @Test
    fun aMegabyteStaysWithinSeconds() {
        val big = ByteArray(1_000_000) { (it % 251).toByte() }
        val started = System.nanoTime()
        val vault = AnsibleVaultCipher.encrypt(big, password)
        assertArrayEquals(big, AnsibleVaultCipher.decrypt(vault, password))
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $ms ms", ms < 10_000)
    }

    /** A letter that isn't hex is named as such, not reported as a wrong password. */
    @Test
    fun aCharacterThatIsNotHexIsNamed() {
        val lines = valid.lines()
        val damaged = lines[0] + "\n" + lines[1].replaceRange(4, 6, "zz") + "\n" + lines.drop(2).joinToString("\n")
        try {
            AnsibleVaultCipher.decrypt(damaged, password)
            fail("decrypted a block with non-hex characters")
        } catch (e: AnsibleVaultCipher.VaultFormatException) {
            assertTrue(e.message, e.message.orEmpty().contains("hex digits"))
        }
    }
}
