package dev.gaphunter.ansiblecompanion.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The 1.2 format Ansible writes when a vault ID is used (`--vault-id dev@prompt`): the same cipher as 1.1, with the
 * vault ID as a fourth field of the header. ansible-core reads the header by splitting it on `;` and stripping each
 * field (`_parse_vaulttext_envelope` in `lib/ansible/parsing/vault/__init__.py`), and writes 1.2 only for a vault ID
 * other than `default` (`format_vaulttext_envelope`).
 */
class AnsibleVaultFormat12Test {

    // Taken as it is from ansible/ansible, test/integration/targets/ansible-vault/format_1_2_AES256.yml (stable-2.20),
    // which the same target opens with the password in its vault-password file. I decrypted it on its own with the
    // Python cryptography library, the one ansible-core uses, to get the expected text.
    private val ansibleVault12 = """
        ${'$'}ANSIBLE_VAULT;1.2;AES256;test_vault_id
        30383835613535356232333534303264656530633664616233386138396563623939626136366537
        3635323530646538626138383136636437616637616430610a386661346563346136326637656461
        64393364343964633364336666333630383164643662343930663432316333633537353938376437
        6134656262373731390a363166356461376663313532343733326438386632623930313366643038
        6133
    """.trimIndent()
    private val ansiblePassword = "test-vault-password"

    private val password = "Xq7-right-pw"
    private val v11 = AnsibleVaultCipher.encrypt("db_password: s3cret".toByteArray(), password)

    private fun refused(what: String, text: String) {
        try {
            AnsibleVaultCipher.decrypt(text, password)
            fail("$what: decrypted")
        } catch (e: AnsibleVaultCipher.VaultFormatException) {
            val message = e.message.orEmpty()
            assertTrue("$what: $message", message.contains("1.1;AES256") && message.contains("1.2;AES256"))
        } catch (e: Exception) {
            fail("$what: ${e.javaClass.simpleName} instead of VaultFormatException")
        }
    }

    private fun withHeader(header: String) = header + "\n" + v11.lines().drop(1).joinToString("\n")

    @Test
    fun ansiblesOwnVersion12VaultDecrypts() {
        assertEquals("foobar\n", String(AnsibleVaultCipher.decrypt(ansibleVault12, ansiblePassword), Charsets.UTF_8))
    }

    @Test
    fun theVaultIdOfAVersion12VaultIsRead() {
        val header = AnsibleVaultCipher.header(ansibleVault12)
        assertEquals("1.2", header.version)
        assertEquals("test_vault_id", header.vaultId)
        val plain = AnsibleVaultCipher.header(v11)
        assertEquals("1.1", plain.version)
        assertNull(plain.vaultId)
    }

    @Test
    fun aWrongPasswordOnAVersion12VaultIsAWrongPassword() {
        try {
            AnsibleVaultCipher.decrypt(ansibleVault12, "example1")
            fail("decrypted with a wrong password")
        } catch (e: AnsibleVaultCipher.WrongPassword) {
            assertTrue(e.message.orEmpty().contains("HMAC"))
        }
    }

    @Test
    fun aVaultIdIsWrittenAsVersion12AndReadBack() {
        val secret = "token: tok-9f8e".toByteArray()
        val vault = AnsibleVaultCipher.encrypt(secret, password, vaultId = "dev")
        assertEquals("\$ANSIBLE_VAULT;1.2;AES256;dev", vault.lines().first())
        assertTrue(vault.lines().drop(1).all { it.length <= 80 && it.matches(Regex("[0-9a-f]+")) })
        assertEquals("dev", AnsibleVaultCipher.header(vault).vaultId)
        assertArrayEquals(secret, AnsibleVaultCipher.decrypt(vault, password))
    }

    @Test
    fun noVaultIdAnEmptyOneOrDefaultIsWrittenAsVersion11() {
        for (id in listOf(null, "", "default")) {
            val vault = AnsibleVaultCipher.encrypt("x".toByteArray(), password, vaultId = id)
            assertEquals("vault ID <$id>", "\$ANSIBLE_VAULT;1.1;AES256", vault.lines().first())
        }
    }

    @Test
    fun theHeaderIsReadTheWayAnsibleReadsIt() {
        val cases = mapOf(
            "\$ANSIBLE_VAULT;1.2;AES256;dev" to "dev",
            "  \$ANSIBLE_VAULT ; 1.2 ; AES256 ; dev  " to "dev",
            "\$ANSIBLE_VAULT;1.2;AES256" to null,
            "\$ANSIBLE_VAULT;1.2;AES256;" to null,
            "\$ANSIBLE_VAULT;1.1;AES256;dev" to "dev",
            "\$ANSIBLE_VAULT;1.2;AES256;dev;extra" to "dev",
        )
        for ((header, id) in cases) {
            val text = withHeader(header)
            assertEquals(header, id, AnsibleVaultCipher.header(text).vaultId)
            assertEquals(header, "db_password: s3cret", String(AnsibleVaultCipher.decrypt(text, password), Charsets.UTF_8))
        }
    }

    @Test
    fun aHeaderOfAnotherVersionOrCipherIsRefusedWithBothSupportedHeaders() {
        refused("version 1.0", withHeader("\$ANSIBLE_VAULT;1.0;AES256"))
        refused("version 2.0", withHeader("\$ANSIBLE_VAULT;2.0;AES256"))
        refused("version 1.1x", withHeader("\$ANSIBLE_VAULT;1.1x;AES256"))
        refused("cipher AES", withHeader("\$ANSIBLE_VAULT;1.1;AES"))
        refused("cipher AES256x", withHeader("\$ANSIBLE_VAULT;1.1;AES256x"))
        refused("no cipher", withHeader("\$ANSIBLE_VAULT;1.1"))
        refused("another magic word", withHeader("\$ANSIBLE_VAULTX;1.1;AES256"))
    }

    @Test
    fun aRefusedHeaderNeverRepeatsWhatItHolds() {
        try {
            AnsibleVaultCipher.decrypt(withHeader("\$ANSIBLE_VAULT;9.9;tok-9f8e7d"), password)
            fail("decrypted")
        } catch (e: AnsibleVaultCipher.VaultFormatException) {
            assertFalse(e.message, e.message.orEmpty().contains("tok-9f8e7d"))
            assertFalse(e.message, e.message.orEmpty().contains("9.9"))
        }
    }

    @Test
    fun aVaultIdThatCantBeWrittenInTheHeaderIsRefusedBeforeEncrypting() {
        for (id in listOf("a b", "a;b", "a@b", "caf" + Char(0xE9), "a" + Char(9) + "b", "a\nb", " dev")) {
            assertFalse("<$id>", AnsibleVaultCipher.isValidVaultId(id))
            try {
                AnsibleVaultCipher.encrypt("x".toByteArray(), password, vaultId = id)
                fail("encrypted with vault ID <$id>")
            } catch (e: AnsibleVaultCipher.VaultFormatException) {
                assertFalse(e.message, e.message.orEmpty().contains(id))
            }
        }
    }

    @Test
    fun aVaultIdOfPrintableAsciiIsAccepted() {
        for (id in listOf("dev", "prod_eu-1.2", "~!#", "x")) {
            assertTrue(id, AnsibleVaultCipher.isValidVaultId(id))
            assertEquals(id, AnsibleVaultCipher.header(AnsibleVaultCipher.encrypt("x".toByteArray(), password, vaultId = id)).vaultId)
        }
    }

    @Test
    fun thePasswordAsBytesIsTheSameKeyAsTheSameTextAsUtf8() {
        val text = "p" + Char(0xE4) + "ssw" + Char(0xF6) + "rd"
        val vault = AnsibleVaultCipher.encrypt("x".toByteArray(), text.toByteArray(Charsets.UTF_8))
        assertEquals("x", String(AnsibleVaultCipher.decrypt(vault, text), Charsets.UTF_8))
    }
}
