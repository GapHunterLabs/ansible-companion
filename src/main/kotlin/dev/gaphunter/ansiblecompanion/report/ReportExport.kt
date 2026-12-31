package dev.gaphunter.ansiblecompanion.report

import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import dev.gaphunter.ansiblecompanion.licensing.MigrationProNotice
import java.nio.file.Files
import java.nio.file.Path

/** The formats a report can be exported in. */
enum class ReportFormat(val menuText: String, val extension: String, val fileName: String, val render: (SafetyReport) -> String) {
    MARKDOWN("Export as Markdown...", "md", "ansible-safety-report.md", MarkdownSafetyReport::render),
    SARIF("Export as SARIF...", "sarif", "ansible-safety-report.sarif", SarifSafetyReport::render),
}

/**
 * Writing a report to a file. The steps that need a person or a dialog (where the project folder is, where to write,
 * running in the background, telling the user) are replaceable so the tests can play them.
 */
object ReportExport {
    const val UPSELL = "The project safety report is part of Ansible Companion Pro."

    const val UPSELL_BASELINE = "The safety baseline is part of Ansible Companion Pro."

    /** How many files a notification names before it counts the rest. */
    private const val NAMED_FILES = 3

    @Volatile
    internal var projectRoot: (Project) -> VirtualFile? = { it.guessProjectDir() }

    @Volatile
    internal var chooseDestination: (Project, ReportFormat, VirtualFile) -> Path? = ::askWhere

    @Volatile
    internal var runInBackground: (Project, String, (ProgressIndicator) -> Unit) -> Unit = ::runTask

    @Volatile
    internal var notify: (Project, String, NotificationType) -> Unit = ::balloon

    /**
     * Reads the baseline in [root], if there is one, scans the Ansible files under [root], then writes the report to
     * [destination], replacing what is there. The file is written only after the whole scan: a canceled scan throws and
     * leaves the destination as it was, and so does a baseline that can't be read ([InvalidBaselineException]), which
     * is read first so a long scan isn't wasted on it.
     */
    fun export(project: Project, root: VirtualFile, format: ReportFormat, destination: Path, indicator: ProgressIndicator?): SafetyReport {
        val baseline = SafetyBaseline.read(root)
        val scanned = ProjectSafetyScan.scan(project, root, MigrationProNotice.builtVersion(), indicator)
        val report = if (baseline == null) scanned else SafetyBaseline.apply(scanned, baseline)
        Files.writeString(destination, format.render(report), Charsets.UTF_8)
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(destination)
        return report
    }

    /**
     * Brings the syntax trees up to date with every open file, so the scan sees an edit made a moment ago, or a file
     * changed on disk and reloaded, and not the text before it. Runs on the UI thread, before the background scan.
     */
    internal fun commitDocuments(project: Project) {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
    }

    /** What the notification says once [report] is written to [destination]. */
    internal fun writtenMessage(report: SafetyReport, destination: Path): String =
        resultMessage(report, destination) + uncheckedNote(report.filesNotReadAsYaml)

    /** Names the YAML files that couldn't be checked, the first [NAMED_FILES] of them; empty when there are none. */
    internal fun uncheckedNote(paths: List<String>): String {
        if (paths.isEmpty()) return ""
        val rest = paths.size - NAMED_FILES
        val named = paths.take(NAMED_FILES).joinToString(", ") + if (rest > 0) " and $rest more" else ""
        return if (paths.size == 1) " 1 YAML file wasn't checked: $named." else " ${paths.size} YAML files weren't checked: $named."
    }

    private fun resultMessage(report: SafetyReport, destination: Path): String {
        val start = "Ansible safety report written to ${destination.fileName}: "
        val files = report.filesChecked
        if (files == 0) return start + "no Ansible files under the project folder."
        val baseline = report.baseline
        val ansibleFiles = if (files == 1) "1 Ansible file" else "$files Ansible files"
        val accepted = if (baseline != null && baseline.accepted > 0) " (${baseline.accepted} accepted in the baseline)" else ""
        val found = report.findings.size
        if (found == 0) return start + (if (baseline == null) "nothing to report" else "nothing new to report") + " in $ansibleFiles$accepted."
        val new = if (baseline == null) "" else "new "
        val findings = if (found == 1) "1 ${new}finding" else "$found ${new}findings"
        val withFindings = report.findings.map { it.path }.distinct().size
        val where = if (withFindings == files) ansibleFiles else "$withFindings of $ansibleFiles"
        return "$start$findings in $where$accepted."
    }

    /** [text] as notification content, which the IDE reads as HTML: a path or a file name can't add markup. */
    internal fun htmlSafe(text: String): String = StringUtil.escapeXmlEntities(text)

    // The vararg constructor is the only one IntelliJ IDEA 2024.3 has; the (title, description, extension) one that
    // replaces it in later versions doesn't exist there and fails at runtime. Spread on purpose, so the call keeps the
    // vararg.
    @Suppress("DEPRECATION")
    private fun askWhere(project: Project, format: ReportFormat, root: VirtualFile): Path? {
        val descriptor = FileSaverDescriptor("Export Ansible Safety Report", "Every safety finding of the project, in one file", *arrayOf(format.extension))
        return FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save(root, format.fileName)?.file?.toPath()
    }

    private fun runTask(project: Project, title: String, work: (ProgressIndicator) -> Unit) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, title, true) {
            override fun run(indicator: ProgressIndicator) = work(indicator)
        })
    }

    /** The notification that says [text], as plain text. */
    internal fun notificationOf(text: String, type: NotificationType): Notification =
        NotificationGroupManager.getInstance().getNotificationGroup("Ansible Companion").createNotification(htmlSafe(text), type)

    private fun balloon(project: Project, text: String, type: NotificationType) {
        notificationOf(text, type).notify(project)
    }
}
