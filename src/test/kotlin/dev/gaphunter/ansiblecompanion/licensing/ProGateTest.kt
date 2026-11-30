package dev.gaphunter.ansiblecompanion.licensing

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Every combination of license answer and grandfathered installation; only an explicit `true` counts as a license. */
class ProGateTest {
    private lateinit var savedLicense: () -> Boolean?
    private lateinit var savedLegacy: () -> Boolean

    @Before
    fun save() {
        savedLicense = ProGate.licenseCheck
        savedLegacy = ProGate.legacyCheck
    }

    @After
    fun restore() {
        ProGate.licenseCheck = savedLicense
        ProGate.legacyCheck = savedLegacy
    }

    @Test
    fun `the moved features need a license or a grandfathered installation`() {
        val cases = listOf(
            Triple(true, false, true),
            Triple(true, true, true),
            Triple(false, true, true),
            Triple(null, true, true),
            Triple(false, false, false),
            Triple(null, false, false), // license facade not ready yet: closed, not open
        )
        for ((license, legacy, expected) in cases) {
            ProGate.licenseCheck = { license }
            ProGate.legacyCheck = { legacy }
            assertEquals("license=$license legacy=$legacy", expected, ProGate.allowsMovedFeatures())
        }
    }

    @Test
    fun `the license is asked every time, not once`() {
        var calls = 0
        ProGate.licenseCheck = { calls++; calls > 1 }
        ProGate.legacyCheck = { false }
        assertEquals(false, ProGate.allowsMovedFeatures())
        assertEquals("a purchase counts at the next check", true, ProGate.allowsMovedFeatures())
    }

    /** A license check that blows up must not take the editor with it: it counts as no license. */
    @Test
    fun `a license check that throws falls back to no license`() {
        ProGate.licenseCheck = { throw IllegalStateException("facade broke") }
        for ((legacy, expected) in listOf(false to false, true to true)) {
            ProGate.legacyCheck = { legacy }
            val result = runCatching { ProGate.allowsMovedFeatures() }
                .getOrElse { throw AssertionError("legacy=$legacy: the exception reached the caller: $it") }
            assertEquals("legacy=$legacy", expected, result)
        }
    }
}
