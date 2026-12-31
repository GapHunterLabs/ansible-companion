package dev.gaphunter.ansiblecompanion.report

/** The title a report gives each safety check, in the order the editor runs them. */
object SafetyChecks {
    val TITLES: Map<String, String> = linkedMapOf(
        "NO_LOG_PASSWORD" to "Password passed without no_log",
        "NO_LOG_VAULT_INCLUDE" to "Vault file loaded without no_log",
        "VALIDATE_CERTS_DISABLED" to "TLS certificate validation turned off",
        "RISKY_FILE_PERMISSIONS" to "File created without an explicit mode",
        "RISKY_OCTAL" to "Decimal mode that looks octal",
        "RISKY_SHELL_PIPE" to "Shell pipeline without pipefail",
        "PACKAGE_LATEST" to "Package installed with state: latest",
        "LATEST_VERSION" to "Checkout of a moving version, HEAD or tip",
        "AVOID_IMPLICIT_COPY_CONTENT" to "copy content that is a dict or a list",
    )

    /** The checks a report lists: the nine, then any other kind among [findings], sorted. */
    fun kindsFor(findings: List<ProjectFinding>): List<String> =
        TITLES.keys.toList() + findings.map { it.kind }.filter { it !in TITLES }.distinct().sorted()
}
