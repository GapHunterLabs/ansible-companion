package dev.gaphunter.ansiblecompanion.report

/** The report as a SARIF 2.1.0 log. */
object SarifSafetyReport {
    const val SCHEMA = "https://json.schemastore.org/sarif-2.1.0.json"

    fun render(report: SafetyReport): String = ""

    /** [path] as a relative URI. */
    internal fun uri(path: String): String = path
}
