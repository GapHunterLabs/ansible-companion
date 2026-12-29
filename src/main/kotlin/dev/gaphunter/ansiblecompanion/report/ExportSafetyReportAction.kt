package dev.gaphunter.ansiblecompanion.report

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction

/** Exports every safety finding of the project in [format]. */
abstract class ExportSafetyReportAction(private val format: ReportFormat) : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
    }

    override fun actionPerformed(e: AnActionEvent) {
    }
}

class ExportMarkdownSafetyReportAction : ExportSafetyReportAction(ReportFormat.MARKDOWN)

class ExportSarifSafetyReportAction : ExportSafetyReportAction(ReportFormat.SARIF)
