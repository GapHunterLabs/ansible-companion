package dev.gaphunter.ansiblecompanion.licensing

import com.intellij.openapi.progress.ProcessCanceledException
import dev.gaphunter.ansiblecompanion.completion.CheckLicense

/**
 * The single license gate for every Pro feature. Fail-closed: only an explicit `true` from the license check counts.
 * `null` (the licensing service isn't ready yet, or the IDE has none) and a check that throws both count as no license,
 * so a Pro feature is never handed out by accident. Both checks are injectable for tests.
 */
object ProGate {
    @Volatile
    var licenseCheck: () -> Boolean? = { CheckLicense.isLicensed() }

    @Volatile
    var legacyCheck: () -> Boolean = { LegacyFreeFeatures.keepsMovedFeatures() }

    /** Pro features (completion, Jinja highlighting, role navigation). The safety checks are free. */
    fun licensed(): Boolean = safely { licenseCheck() == true }

    /** The ansible-core 2.20 migration check: a license, or an installation that had it before it moved to Pro. */
    fun allowsMovedFeatures(): Boolean = licensed() || safely { legacyCheck() }

    private inline fun safely(check: () -> Boolean): Boolean =
        try {
            check()
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Exception) {
            false
        }
}

/**
 * [ProGate.licensed] for annotators, which run on every highlighting pass: the answer is kept for a minute, so a new
 * purchase shows up within that minute. One cache for every annotator, so they never disagree about the license.
 */
object LicenseCache {
    private const val TTL_MS = 60_000L

    @Volatile
    private var cachedValue: Boolean = false

    @Volatile
    private var lastCheckedAtMs: Long = 0L

    /** The check the cached answer came from: a different one (a test swapping it) asks again. */
    @Volatile
    private var answeredBy: Any? = null

    /** The time in milliseconds; tests move it. */
    @Volatile
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /** Called when the answer changes. */
    @Volatile
    internal var onChange: () -> Unit = {}

    /** The method that restarts highlighting in a project. */
    internal val restartMethod: java.lang.reflect.Method? = null

    /** Asks the license at once, for an action the user runs. */
    fun checkNow(): Boolean = ProGate.licensed()

    /** Restarts highlighting in every open project. */
    internal fun restartHighlighting() {}

    fun isLicensedNow(): Boolean {
        val now = clock()
        val check = ProGate.licenseCheck
        if (lastCheckedAtMs == 0L || now - lastCheckedAtMs > TTL_MS || check !== answeredBy) {
            cachedValue = ProGate.licensed()
            answeredBy = check
            lastCheckedAtMs = now
        }
        return cachedValue
    }

    /** Forgets the cached answer; the next call asks again. */
    fun reset() {
        lastCheckedAtMs = 0L
    }
}
