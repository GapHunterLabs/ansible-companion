package dev.gaphunter.ansiblecompanion.licensing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The grandfathering decision at its edges: around the cutoff, far from it, and every stamp that isn't a plain date. */
class LegacyFreeFeaturesEdgeTest {

    @Test
    fun `the cutoff is the one announced with 2026_6_0`() {
        assertEquals(LocalDate.of(2026, 11, 2), LegacyFreeFeatures.CUTOFF)
    }

    @Test
    fun `dates around and far from the cutoff`() {
        val cutoff = LegacyFreeFeatures.CUTOFF
        assertTrue(LegacyFreeFeatures.keeps(cutoff.minusDays(1).toString()))
        assertTrue(LegacyFreeFeatures.keeps("2020-01-01"))
        assertFalse(LegacyFreeFeatures.keeps(cutoff.toString()))
        assertFalse(LegacyFreeFeatures.keeps(cutoff.plusDays(1).toString()))
        assertFalse(LegacyFreeFeatures.keeps("2099-12-31"))
    }

    /** Anything but the ISO date recordFirstSeen writes is treated as no stamp: a new installation, without the moved features. */
    @Test
    fun `a stamp that isn't a plain date never grants the moved features`() {
        for (stamp in listOf("", " ", "2026-10-01 ", " 2026-10-01", "2026-13-01", "2026-02-30", "2026-10-01T10:00:00",
            "01/10/2026", "true", "null", "\u0000")) {
            assertFalse("'$stamp'", LegacyFreeFeatures.keeps(stamp))
        }
    }
}
