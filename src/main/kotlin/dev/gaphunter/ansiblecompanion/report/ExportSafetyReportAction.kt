package dev.gaphunter.ansiblecompanion.report

import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProUpsell
import java.io.IOException

/**
 * Exports every safety finding of the project in [format]. Pro: without a license the action is marked "(Pro)" and
 * opens the license dialog instead. The license is asked again when the action runs, not only when the menu is drawn.
 * The scan reads no index, so the action works while the IDE is indexing.
 */
abstract class ExportSafetyReportAction(private val format: ReportFormat) : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
        e.presentation.text = ProUpsell.label(format.menuText)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!LicenseCache.checkNow()) {
            ProUpsell.request(ReportExport.UPSELL)
            return
        }
        val root = ReportExport.projectRoot(project)
        if (root == null) {
            ReportExport.notify(project, "The Ansible safety report needs a project folder to scan.", NotificationType.WARNING)
            return
        }
        val destination = ReportExport.chooseDestination(project, format, root) ?: return
        ReportExport.commitDocuments(project)
        ReportExport.runInBackground(project, "Exporting the Ansible safety report") { indicator ->
            val (text, type) = try {
                ReportExport.writtenMessage(ReportExport.export(project, root, format, destination, indicator), destination) to
                    NotificationType.INFORMATION
            } catch (ex: InvalidBaselineException) {
                "The Ansible safety report wasn't written: ${ex.message}. Fix the file, or save the baseline again." to NotificationType.ERROR
            } catch (ex: IOException) {
                "The Ansible safety report couldn't be written to $destination: ${ex.message ?: ex.javaClass.simpleName}" to
                    NotificationType.ERROR
            }
            ReportExport.notify(project, text, type)
        }
    }
}

class ExportMarkdownSafetyReportAction : ExportSafetyReportAction(ReportFormat.MARKDOWN)

class ExportSarifSafetyReportAction : ExportSafetyReportAction(ReportFormat.SARIF)
