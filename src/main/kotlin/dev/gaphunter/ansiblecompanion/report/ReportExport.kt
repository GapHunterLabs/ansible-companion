package dev.gaphunter.ansiblecompanion.report

import com.intellij.notification.NotificationType
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Path

/** The formats a report can be exported in. */
enum class ReportFormat(val menuText: String, val extension: String, val fileName: String, val render: (SafetyReport) -> String) {
    MARKDOWN("Export as Markdown...", "md", "ansible-safety-report.md", MarkdownSafetyReport::render),
    SARIF("Export as SARIF...", "sarif", "ansible-safety-report.sarif", SarifSafetyReport::render),
}

/** Writing a report to a file. */
object ReportExport {
    @Volatile
    internal var projectRoot: (Project) -> VirtualFile? = { null }

    @Volatile
    internal var chooseDestination: (Project, ReportFormat, VirtualFile) -> Path? = { _, _, _ -> null }

    @Volatile
    internal var runInBackground: (Project, String, (ProgressIndicator) -> Unit) -> Unit = { _, _, _ -> }

    @Volatile
    internal var notify: (Project, String, NotificationType) -> Unit = { _, _, _ -> }
}
