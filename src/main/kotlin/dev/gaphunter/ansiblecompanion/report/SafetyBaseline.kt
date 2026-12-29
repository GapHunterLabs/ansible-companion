package dev.gaphunter.ansiblecompanion.report

/** One accepted finding, as the baseline file stores it. */
data class BaselineEntry(val path: String, val check: String, val module: String, val task: String)

/** The baseline file can't be used; the message names the file and what is wrong, never a value it holds. */
class InvalidBaselineException(message: String) : Exception(message)

/** The findings a team accepted, kept in [FILE_NAME] in the project folder. Red stub: nothing is matched yet. */
object SafetyBaseline {
    const val FILE_NAME = ".gaphunter-ansible-baseline.json"

    const val MAX_BYTES = 8 * 1024 * 1024

    fun entryOf(finding: ProjectFinding) = BaselineEntry(finding.path, finding.kind, finding.module, finding.task)

    fun render(findings: List<ProjectFinding>): String = ""

    fun parse(bytes: ByteArray): List<BaselineEntry> = emptyList()

    fun apply(report: SafetyReport, baseline: List<BaselineEntry>): SafetyReport = report
}
