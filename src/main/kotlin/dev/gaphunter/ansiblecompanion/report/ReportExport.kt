package dev.gaphunter.ansiblecompanion.report

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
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

    /** [text] as notification content, which the IDE reads as HTML: a path or a file name can't add markup. */
    internal fun htmlSafe(text: String): String = text

    @Volatile
    internal var projectRoot: (Project) -> VirtualFile? = { it.guessProjectDir() }

    @Volatile
    internal var chooseDestination: (Project, ReportFormat, VirtualFile) -> Path? = ::askWhere

    @Volatile
    internal var runInBackground: (Project, String, (ProgressIndicator) -> Unit) -> Unit = ::runTask

    @Volatile
    internal var notify: (Project, String, NotificationType) -> Unit = ::balloon

    /**
     * Scans the Ansible files under [root], then writes the report to [destination], replacing what is there. The file
     * is written only after the whole scan: a canceled scan throws and leaves the destination as it was.
     */
    fun export(project: Project, root: VirtualFile, format: ReportFormat, destination: Path, indicator: ProgressIndicator?): SafetyReport {
        val report = ProjectSafetyScan.scan(project, root, MigrationProNotice.builtVersion(), indicator)
        Files.writeString(destination, format.render(report), Charsets.UTF_8)
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(destination)
        return report
    }

    /** What the notification says once [report] is written to [destination]. */
    internal fun writtenMessage(report: SafetyReport, destination: Path): String {
        val start = "Ansible safety report written to ${destination.fileName}: "
        val files = report.filesChecked
        if (files == 0) return start + "no Ansible files under the project folder."
        val ansibleFiles = if (files == 1) "1 Ansible file" else "$files Ansible files"
        val found = report.findings.size
        if (found == 0) return start + "nothing to report in $ansibleFiles."
        val findings = if (found == 1) "1 finding" else "$found findings"
        val withFindings = report.findings.map { it.path }.distinct().size
        return start + if (withFindings == files) "$findings in $ansibleFiles." else "$findings in $withFindings of $ansibleFiles."
    }

    // The vararg constructor is the only one IntelliJ IDEA 2024.3 has; the (title, description, extension) one that
    // replaces it from 2025.2 doesn't exist there and fails at runtime. Spread on purpose, so the call keeps the vararg.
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

    private fun balloon(project: Project, text: String, type: NotificationType) {
        NotificationGroupManager.getInstance().getNotificationGroup("Ansible Companion").createNotification(text, type).notify(project)
    }
}
