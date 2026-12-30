package dev.gaphunter.ansiblecompanion.licensing

import dev.gaphunter.ansiblecompanion.completion.CheckLicense

/** What a Pro feature does when a free user picks it: open the license dialog with [message]. */
object ProUpsell {
    /** Replaceable so a test can see the request without a dialog. */
    @Volatile
    internal var request: (message: String) -> Unit = { CheckLicense.requestLicense(it) }

    /** The menu text of a Pro action: [text] as it is with a license, marked "(Pro)" without one. */
    fun label(text: String): String = if (LicenseCache.isLicensedNow()) text else "$text (Pro)"
}
