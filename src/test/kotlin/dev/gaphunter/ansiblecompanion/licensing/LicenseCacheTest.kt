package dev.gaphunter.ansiblecompanion.licensing

import com.intellij.openapi.progress.ProcessCanceledException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * The one cache every frequent caller shares: what it keeps, for how long, what it never keeps (an answer from a license
 * service that isn't ready yet), and when it tells the editor to highlight again.
 */
class LicenseCacheTest {
    private lateinit var savedLicense: () -> Boolean?
    private lateinit var savedClock: () -> Long
    private lateinit var savedOnChange: () -> Unit

    private var now = 1_000_000L
    private var calls = 0
    private var restarts = 0

    @Before
    fun save() {
        savedLicense = ProGate.licenseCheck
        savedClock = LicenseCache.clock
        savedOnChange = LicenseCache.onChange
        LicenseCache.clock = { now }
        LicenseCache.onChange = { restarts++ }
        LicenseCache.reset()
    }

    @After
    fun restore() {
        ProGate.licenseCheck = savedLicense
        LicenseCache.clock = savedClock
        LicenseCache.onChange = savedOnChange
        LicenseCache.reset()
    }

    /** A check that gives the answers in order, then keeps giving the last one, and counts how often it was asked. */
    private fun answers(vararg values: Boolean?) {
        ProGate.licenseCheck = {
            val answer = values[minOf(calls, values.size - 1)]
            calls++
            answer
        }
    }

    @Test
    fun `a definite answer is kept for a minute and asked again after it`() {
        answers(false, true)
        assertFalse(LicenseCache.isLicensedNow())
        now += 60_000
        assertFalse("still within the minute", LicenseCache.isLicensedNow())
        assertEquals(1, calls)
        now += 1
        assertTrue("asked again once the minute is over", LicenseCache.isLicensedNow())
        assertEquals(2, calls)
    }

    @Test
    fun `an answer from a license service that isn't ready yet isn't kept`() {
        answers(null, null, true)
        assertFalse("not ready counts as no license", LicenseCache.isLicensedNow())
        assertFalse(LicenseCache.isLicensedNow())
        assertTrue("the license is seen as soon as the service answers", LicenseCache.isLicensedNow())
        assertEquals(3, calls)
        assertTrue(LicenseCache.isLicensedNow())
        assertEquals("a real answer is kept", 3, calls)
    }

    @Test
    fun `a license that shows up later restarts the highlighting once`() {
        answers(null, true)
        assertFalse(LicenseCache.isLicensedNow())
        assertEquals(0, restarts)
        assertTrue(LicenseCache.isLicensedNow())
        assertEquals(1, restarts)
        now += 120_000
        assertTrue(LicenseCache.isLicensedNow())
        assertEquals("the same answer again restarts nothing", 1, restarts)
    }

    @Test
    fun `a license that goes away restarts the highlighting too`() {
        answers(true, false)
        assertTrue(LicenseCache.isLicensedNow())
        now += 60_001
        assertFalse(LicenseCache.isLicensedNow())
        assertEquals(1, restarts)
    }

    @Test
    fun `the first answer restarts nothing, whatever it is`() {
        for (first in listOf(true, false, null)) {
            calls = 0
            restarts = 0
            LicenseCache.reset()
            answers(first)
            LicenseCache.isLicensedNow()
            assertEquals("first answer $first", 0, restarts)
        }
    }

    @Test
    fun `an answer that doesn't change restarts nothing`() {
        answers(null, null, false, false)
        repeat(3) { assertFalse(LicenseCache.isLicensedNow()) }
        now += 60_001
        assertFalse(LicenseCache.isLicensedNow())
        assertEquals(0, restarts)
    }

    @Test
    fun `a check that throws counts as no license and is kept for the minute`() {
        ProGate.licenseCheck = { calls++; throw IllegalStateException("facade broke") }
        assertFalse(LicenseCache.isLicensedNow())
        assertFalse(LicenseCache.isLicensedNow())
        assertEquals(1, calls)
    }

    @Test
    fun `checking now asks at once, and the cache keeps that answer`() {
        answers(false, true)
        assertFalse(LicenseCache.isLicensedNow())
        assertTrue("an action the user runs sees a license bought a moment ago", LicenseCache.checkNow())
        assertEquals(2, calls)
        assertTrue("highlighting sees it too, without waiting the minute", LicenseCache.isLicensedNow())
        assertEquals("and without asking again", 2, calls)
        assertEquals(1, restarts)
    }

    @Test
    fun `checking now with a service that isn't ready keeps nothing`() {
        answers(null, true)
        assertFalse(LicenseCache.checkNow())
        assertTrue(LicenseCache.isLicensedNow())
        assertEquals(2, calls)
    }

    /**
     * A check whose first question is still waiting when a second one, asked inside it, gets [newer]; then the first one
     * gets [older]. Any question after those gets [later].
     */
    private fun lateAnswer(older: Boolean?, newer: Boolean?, later: Boolean? = newer) {
        ProGate.licenseCheck = {
            calls++
            when (calls) {
                1 -> {
                    LicenseCache.checkNow()
                    older
                }
                2 -> newer
                else -> later
            }
        }
    }

    @Test
    fun `a no that arrives late doesn't replace a newer yes`() {
        lateAnswer(older = false, newer = true)
        assertTrue("the late question gives the newer answer", LicenseCache.isLicensedNow())
        assertTrue("and the newer answer stays", LicenseCache.isLicensedNow())
        assertEquals("kept, not asked again", 2, calls)
        assertEquals("the discarded answer restarts nothing", 0, restarts)
    }

    @Test
    fun `a yes that arrives late doesn't replace a newer no`() {
        lateAnswer(older = true, newer = false)
        assertFalse(LicenseCache.isLicensedNow())
        assertFalse(LicenseCache.isLicensedNow())
        assertEquals(2, calls)
        assertEquals(0, restarts)
    }

    @Test
    fun `a service that wasn't ready doesn't make a newer answer be asked again`() {
        lateAnswer(older = null, newer = true, later = false)
        assertTrue(LicenseCache.isLicensedNow())
        assertTrue("still the newer answer", LicenseCache.isLicensedNow())
        assertEquals(2, calls)
    }

    @Test
    fun `a definite answer counts when the newer question had none`() {
        lateAnswer(older = true, newer = null, later = false)
        assertTrue(LicenseCache.isLicensedNow())
        assertTrue("kept for the minute", LicenseCache.isLicensedNow())
        assertEquals(2, calls)
    }

    @Test
    fun `answers that arrive in order each replace the one before`() {
        answers(true, false, true)
        assertTrue(LicenseCache.checkNow())
        assertFalse(LicenseCache.checkNow())
        assertTrue(LicenseCache.checkNow())
        assertEquals(2, restarts)
    }

    @Test
    fun `a restart that fails doesn't change the answer`() {
        LicenseCache.onChange = { restarts++; throw IllegalStateException("no project") }
        answers(null, true)
        assertFalse(LicenseCache.isLicensedNow())
        val answer = runCatching { LicenseCache.isLicensedNow() }
            .getOrElse { throw AssertionError("the failed restart reached the caller: $it") }
        assertTrue(answer)
    }

    @Test
    fun `a cancelled check is passed on`() {
        ProGate.licenseCheck = { throw ProcessCanceledException() }
        try {
            LicenseCache.isLicensedNow()
            fail("ProcessCanceledException was swallowed")
        } catch (e: ProcessCanceledException) {
            // the platform needs it
        }
    }

    @Test
    fun `the restart outside an IDE does nothing and doesn't throw`() {
        LicenseCache.restartHighlighting()
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    class BothRestarts {
        fun restart() {}

        fun restart(reason: Any) {}
    }

    @Suppress("unused")
    class OldRestart {
        fun restart() {}
    }

    class NoRestart

    @Test
    fun `the restart with a reason is preferred where the platform has it`() {
        assertEquals(1, LicenseCache.restartMethodOf(BothRestarts::class.java)?.parameterCount)
    }

    @Test
    fun `the restart without a reason is used where it is the only one`() {
        assertEquals(0, LicenseCache.restartMethodOf(OldRestart::class.java)?.parameterCount)
    }

    @Test
    fun `a class with no restart gives none`() {
        assertEquals(null, LicenseCache.restartMethodOf(NoRestart::class.java))
    }

    class CountingRestarts {
        var plain = 0
        val reasons = mutableListOf<Any>()

        fun restart() {
            plain++
        }

        fun restart(reason: Any) {
            reasons += reason
        }
    }

    class CancelledRestart {
        val cancellation = ProcessCanceledException()

        fun restart(): Unit = throw cancellation
    }

    class BrokenRestart {
        fun restart(): Unit = throw IllegalStateException("project closed")
    }

    @Test
    fun `restarting one project calls the method once, with a reason when it takes one`() {
        val target = CountingRestarts()
        LicenseCache.restartOne(target, CountingRestarts::class.java.getMethod("restart"))
        LicenseCache.restartOne(target, CountingRestarts::class.java.getMethod("restart", Any::class.java))
        assertEquals(1, target.plain)
        assertEquals(1, target.reasons.size)
        assertTrue(target.reasons.single().toString().contains("license"))
    }

    @Test
    fun `a cancellation inside the restart passes on, unwrapped`() {
        val target = CancelledRestart()
        try {
            LicenseCache.restartOne(target, CancelledRestart::class.java.getMethod("restart"))
            fail("the cancellation was swallowed")
        } catch (e: ProcessCanceledException) {
            assertTrue("the cancellation the method threw, not a wrapper", e === target.cancellation)
        }
    }

    @Test
    fun `a restart that throws, or doesn't fit the object, is logged and doesn't throw`() {
        LicenseCache.restartOne(BrokenRestart(), BrokenRestart::class.java.getMethod("restart"))
        LicenseCache.restartOne(NoRestart(), OldRestart::class.java.getMethod("restart"))
    }
}
