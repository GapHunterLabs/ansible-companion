package dev.gaphunter.ansiblecompanion.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The password as ansible-vault reads it: `strip()` on its UTF-8 bytes (`PromptVaultSecret.ask_vault_passwords` in
 * `lib/ansible/parsing/vault/__init__.py`), which drops the six ASCII whitespace characters at either end, and two
 * prompts that must match when encrypting.
 */
class VaultPasswordTest {
    private val vt = Char(0x0B)
    private val ff = Char(0x0C)

    private fun chars(s: String) = s.toCharArray()

    @Test
    fun theSixAsciiSpacesAreStrippedFromBothEnds() {
        val typed = charArrayOf(' ', '\t', '\n', '\r', vt, ff, 'p', ' ', 'w', ff, vt, '\r', '\n', '\t', ' ')
        assertEquals("p w", String(VaultPassword.strip(typed)))
    }

    @Test
    fun otherSpacesAreKeptBecauseAnsibleKeepsThem() {
        val nbsp = Char(0xA0)
        val emSpace = Char(0x2003)
        val ideographic = Char(0x3000)
        for (space in listOf(nbsp, emSpace, ideographic)) {
            val typed = "${space}pw$space"
            assertEquals(Integer.toHexString(space.code), typed, String(VaultPassword.strip(chars(typed))))
            assertFalse(Integer.toHexString(space.code), VaultPassword.hasEdgeSpaces(chars(typed)))
        }
    }

    @Test
    fun stripReturnsANewArrayAndLeavesTheTypedOneAlone() {
        val typed = chars(" pw ")
        val stripped = VaultPassword.strip(typed)
        assertEquals(" pw ", String(typed))
        stripped.fill(Char(0))
        assertEquals(" pw ", String(typed))
    }

    @Test
    fun theShortestPasswordsStrip() {
        assertEquals("", String(VaultPassword.strip(CharArray(0))))
        assertEquals("", String(VaultPassword.strip(chars(" "))))
        assertEquals("", String(VaultPassword.strip(chars(" \t "))))
        assertEquals("x", String(VaultPassword.strip(chars("x"))))
        assertEquals("x", String(VaultPassword.strip(chars(" x"))))
        assertEquals("x", String(VaultPassword.strip(chars("x "))))
    }

    @Test
    fun edgeSpacesAreFoundAtEitherEndOnly() {
        assertTrue(VaultPassword.hasEdgeSpaces(chars(" pw")))
        assertTrue(VaultPassword.hasEdgeSpaces(chars("pw\t")))
        assertTrue(VaultPassword.hasEdgeSpaces(chars(" ")))
        assertFalse(VaultPassword.hasEdgeSpaces(chars("p w")))
        assertFalse(VaultPassword.hasEdgeSpaces(chars("pw")))
        assertFalse(VaultPassword.hasEdgeSpaces(CharArray(0)))
    }

    @Test
    fun anEmptyOrBlankPasswordIsTheFirstProblem() {
        assertEquals(VaultPassword.EMPTY, VaultPassword.encryptProblem(CharArray(0), CharArray(0), ""))
        assertEquals(VaultPassword.EMPTY, VaultPassword.encryptProblem(chars("  "), chars("  "), ""))
        assertEquals(VaultPassword.EMPTY, VaultPassword.encryptProblem(chars(" "), chars("other"), "a b"))
    }

    @Test
    fun twoPasswordsThatDifferAreRefused() {
        assertEquals(VaultPassword.MISMATCH, VaultPassword.encryptProblem(chars("right-pw"), chars("rihgt-pw"), ""))
        assertEquals(VaultPassword.MISMATCH, VaultPassword.encryptProblem(chars("right-pw"), CharArray(0), ""))
        assertEquals(VaultPassword.MISMATCH, VaultPassword.encryptProblem(chars("right-pw"), chars("right-pwx"), ""))
        assertEquals(VaultPassword.MISMATCH, VaultPassword.encryptProblem(chars("Right-pw"), chars("right-pw"), "dev"))
    }

    @Test
    fun twoPasswordsThatMatchOnceStrippedMatchAsTheyDoForAnsible() {
        assertNull(VaultPassword.encryptProblem(chars("right-pw "), chars("right-pw"), ""))
        assertNull(VaultPassword.encryptProblem(chars("right-pw"), chars("right-pw"), ""))
    }

    @Test
    fun aVaultIdIsCheckedOnceTrimmed() {
        assertNull(VaultPassword.encryptProblem(chars("pw"), chars("pw"), "dev"))
        assertNull(VaultPassword.encryptProblem(chars("pw"), chars("pw"), "  dev  "))
        assertNull(VaultPassword.encryptProblem(chars("pw"), chars("pw"), "   "))
        for (id in listOf("a b", "a;b", "a@b", "caf" + Char(0xE9))) {
            assertEquals(id, VaultPassword.BAD_VAULT_ID, VaultPassword.encryptProblem(chars("pw"), chars("pw"), id))
        }
    }

    @Test
    fun theLabelIsTheTrimmedVaultIdOrNoneForBlankAndDefault() {
        assertEquals("dev", VaultPassword.label("dev"))
        assertEquals("dev", VaultPassword.label(" dev\t"))
        assertNull(VaultPassword.label(""))
        assertNull(VaultPassword.label("   "))
        assertNull(VaultPassword.label("default"))
        assertNull(VaultPassword.label(" default "))
    }

    @Test
    fun thePasswordReachesTheBlockAsUtf8AndIsZeroedAfterIt() {
        val text = "p" + Char(0xE4) + "ss" + Char(0x20AC)
        var seen: ByteArray? = null
        val result = VaultPassword.withUtf8(chars(text)) { bytes ->
            assertArrayEquals(text.toByteArray(Charsets.UTF_8), bytes)
            seen = bytes
            42
        }
        assertEquals(42, result)
        assertTrue(seen!!.all { it.toInt() == 0 })
    }

    @Test
    fun theBytesAreZeroedWhenTheBlockFails() {
        var seen: ByteArray? = null
        try {
            VaultPassword.withUtf8(chars("right-pw")) { bytes ->
                seen = bytes
                throw IllegalStateException("boom")
            }
            fail("the block's exception was lost")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        assertTrue(seen!!.all { it.toInt() == 0 })
    }

    @Test
    fun aCharacterThatIsNotUtf8IsRefusedAndTheBlockNeverRuns() {
        for (typed in listOf(charArrayOf('p', Char(0xD800), 'w'), charArrayOf(Char(0xDC00)), charArrayOf('p', Char(0xD800)))) {
            var ran = false
            try {
                VaultPassword.withUtf8(typed) { ran = true }
                fail("encoded a lone surrogate")
            } catch (e: VaultEditorOps.Refused) {
                assertEquals(VaultPassword.NOT_UTF8, e.message)
            }
            assertFalse(ran)
        }
    }

    @Test
    fun aPairedSurrogateIsOneCharacterOfUtf8() {
        val emoji = String(Character.toChars(0x1F511))
        VaultPassword.withUtf8(chars("k$emoji")) { bytes -> assertEquals(5, bytes.size) }
    }
}
