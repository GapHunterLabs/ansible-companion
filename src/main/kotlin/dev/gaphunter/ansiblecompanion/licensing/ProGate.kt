package dev.gaphunter.ansiblecompanion.licensing

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.ProjectManager
import dev.gaphunter.ansiblecompanion.completion.CheckLicense
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * The single license gate for every Pro feature. Fail-closed: only an explicit `true` from the license check counts.
 * `null` (the licensing service isn't ready yet, or the IDE has none) and a check that throws both count as no license,
 * so a Pro feature is never handed out by accident. Both checks are injectable for tests.
 *
 * This asks the license service every time. What runs often (highlighting, completion, navigation, inspections) goes
 * through [LicenseCache] instead; an action the user runs goes through [LicenseCache.checkNow].
 */
object ProGate {
    @Volatile
    var licenseCheck: () -> Boolean? = { CheckLicense.isLicensed() }

    @Volatile
    var legacyCheck: () -> Boolean = { LegacyFreeFeatures.keepsMovedFeatures() }

    /** Pro features (completion, Jinja highlighting, role navigation, fixes, reports). The safety checks are free. */
    fun licensed(): Boolean = answer(licenseCheck) == true

    /** The ansible-core 2.20 migration check: a license, or an installation that had it before it moved to Pro. */
    fun allowsMovedFeatures(): Boolean = licensed() || keepsMovedFeatures()

    /** The same as [allowsMovedFeatures], with the license read from [LicenseCache]: for an inspection's every pass. */
    fun allowsMovedFeaturesCached(): Boolean = LicenseCache.isLicensedNow() || keepsMovedFeatures()

    private fun keepsMovedFeatures(): Boolean = safely { legacyCheck() }

    /**
     * What [check] says: `null` while the license service isn't ready, `false` when the check throws. [onFailure] is
     * called then, to tell that `false` from one the service gave.
     */
    internal fun answer(check: () -> Boolean?, onFailure: () -> Unit = {}): Boolean? =
        try {
            check()
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Exception) {
            onFailure()
            false
        }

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
 * [ProGate.licensed] for whatever runs often: annotators, inspections, completion and navigation, so they never disagree
 * about the license and the license service is asked at most once a minute.
 *
 * - A definite answer (`true`, `false`, or a check that throws) is kept for a minute.
 * - `null`, a license service that isn't ready yet (the IDE is still starting), is never kept: it counts as no license
 *   and the next call asks again, so a valid license shows as soon as the service answers.
 * - [checkNow] asks at once and keeps that answer: an action the user runs sees a license bought a moment ago, and so
 *   does everything else from then on.
 * - When the answer changes from the one given before, highlighting is restarted in every open project, so what was
 *   drawn without the license (or with it) is drawn again. The first answer restarts nothing.
 * - Two questions can be waiting at once, and their answers can arrive in either order. An answer that arrives after a
 *   definite answer to a later question is discarded, and its caller gets the later one.
 */
object LicenseCache {
    private const val TTL_MS = 60_000L

    /** The time in milliseconds; tests move it. */
    @Volatile
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /** Called, outside the lock, when the answer changes; by default it restarts highlighting in every open project. */
    @Volatile
    internal var onChange: () -> Unit = { restartHighlighting() }

    private val lock = Any()
    private var kept = false
    private var cachedValue = false
    private var checkedAtMs = 0L

    /** The check the kept answer came from: a different one (a test swapping it) asks again. */
    private var answeredBy: Any? = null

    /** The answer given last, to tell a change; `null` before the first one. */
    private var served: Boolean? = null

    /** How many times the license was asked: each question takes the next number before it is asked. */
    private var questions = 0L

    /** The number of the latest question that got a definite answer. */
    private var latestAnswered = 0L

    /** Whether the last answer was a `false` that the license service gave, not a check that threw. */
    private var refused = false

    fun isLicensedNow(): Boolean {
        val check = ProGate.licenseCheck
        val now = clock()
        synchronized(lock) {
            if (kept && check === answeredBy && now - checkedAtMs in 0..TTL_MS) return cachedValue
        }
        return ask(check, now)
    }

    /** Asks the license at once, for an action the user runs, and keeps the answer for everything else. */
    fun checkNow(): Boolean = ask(ProGate.licenseCheck, clock())

    /**
     * True only when the last answer was a definite no from the license service. A service that isn't ready yet and a
     * check that failed also count as no license, but they don't say that the user has none.
     */
    fun knownUnlicensed(): Boolean = synchronized(lock) { refused }

    /** Forgets the kept answer and the last one given; the next call asks again and restarts nothing. */
    fun reset() {
        synchronized(lock) {
            kept = false
            served = null
            refused = false
        }
    }

    private fun ask(check: () -> Boolean?, now: Long): Boolean {
        val question = synchronized(lock) { ++questions }
        var failed = false
        val answer = ProGate.answer(check) { failed = true }
        val value = answer == true
        val changed: Boolean
        synchronized(lock) {
            if (question < latestAnswered) return cachedValue
            if (answer != null) latestAnswered = question
            cachedValue = value
            answeredBy = check
            checkedAtMs = now
            kept = answer != null
            refused = answer == false && !failed
            changed = served != null && served != value
            served = value
        }
        if (changed) {
            try {
                onChange()
            } catch (e: ProcessCanceledException) {
                throw e
            } catch (e: Exception) {
                // Highlighting catches up on its next pass; the answer stands.
            }
        }
        return value
    }

    /**
     * `DaemonCodeAnalyzer.restart(Object reason)` where the platform has it (2026.3 deprecates `restart()` for it), and
     * `restart()` on the older ones this plugin supports, which don't have the other. Looked up by reflection so each
     * platform calls the method it doesn't deprecate.
     */
    internal val restartMethod: Method? by lazy { restartMethodOf(DaemonCodeAnalyzer::class.java) }

    /** The restart [type] offers: the one with a reason when it has it, else the one without; `null` with neither. */
    internal fun restartMethodOf(type: Class<*>): Method? =
        runCatching { type.getMethod("restart", Any::class.java) }.getOrNull()
            ?: runCatching { type.getMethod("restart") }.getOrNull()

    /**
     * Restarts highlighting in every open project, later on the UI thread. Outside an IDE, or with no restart method
     * ([method] `null`), it does nothing: the answer is already stored and highlighting catches up on its next pass.
     */
    internal fun restartHighlighting(method: Method? = restartMethod) {
        val app = ApplicationManager.getApplication() ?: return
        if (method == null) return
        app.invokeLater(
            {
                val projects = ProjectManager.getInstanceIfCreated()?.openProjects ?: return@invokeLater
                for (project in projects) {
                    if (!project.isDisposed) restartOne(DaemonCodeAnalyzer.getInstance(project), method)
                }
            },
            ModalityState.nonModal(),
        )
    }

    /**
     * Calls [method] on [analyzer]. A cancellation passes on, also when reflection wraps it; anything else (a project
     * closed meanwhile, a method that no longer takes these arguments) is logged and the other projects still restart.
     */
    internal fun restartOne(analyzer: Any, method: Method) {
        try {
            if (method.parameterCount == 1) method.invoke(analyzer, RESTART_REASON) else method.invoke(analyzer)
        } catch (e: InvocationTargetException) {
            val cause = e.targetException
            if (cause is ProcessCanceledException) throw cause
            LOG.warn("Couldn't restart highlighting after the license changed", cause)
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("Couldn't restart highlighting after the license changed", e)
        }
    }

    private const val RESTART_REASON = "Ansible Companion license changed"
    private val LOG = Logger.getInstance(LicenseCache::class.java)
}
