package dev.gaphunter.ansiblecompanion.licensing

import com.intellij.ide.util.PropertiesComponent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.runBlocking
import java.time.LocalDate

/** The first-run stamp is written once and never moved, so updating later can't take the grandfathered features away. */
class FirstSeenTest : BasePlatformTestCase() {
    private val key = "dev.gaphunter.ansiblecompanion.firstSeen"
    private var saved: String? = null

    override fun setUp() {
        super.setUp()
        saved = PropertiesComponent.getInstance().getValue(key)
        PropertiesComponent.getInstance().unsetValue(key)
    }

    override fun tearDown() {
        try {
            PropertiesComponent.getInstance().setValue(key, saved)
        } finally {
            super.tearDown()
        }
    }

    fun `test the stamp is written once`() {
        LegacyFreeFeatures.recordFirstSeen(LocalDate.of(2026, 10, 1))
        LegacyFreeFeatures.recordFirstSeen(LocalDate.of(2026, 12, 1))
        assertEquals("2026-10-01", PropertiesComponent.getInstance().getValue(key))
        assertTrue(LegacyFreeFeatures.keepsMovedFeatures())
    }

    fun `test a first run on or after the cutoff keeps nothing`() {
        LegacyFreeFeatures.recordFirstSeen(LegacyFreeFeatures.CUTOFF)
        assertFalse(LegacyFreeFeatures.keepsMovedFeatures())
    }

    fun `test no stamp yet keeps nothing`() {
        assertFalse(LegacyFreeFeatures.keepsMovedFeatures())
    }

    fun `test the startup activity stamps today`() {
        runBlocking { FirstSeenStartupActivity().execute(project) }
        assertEquals(LocalDate.now().toString(), PropertiesComponent.getInstance().getValue(key))
    }
}
