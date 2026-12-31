package dev.gaphunter.ansiblecompanion.report

import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.MigrationProNotice
import dev.gaphunter.ansiblecompanion.licensing.ProUpsell
import java.io.IOException

/**
 * Accepts the project's current safety findings: writes them to the baseline file in the project folder, so the reports
 * exported after it list only new findings. Saving again replaces the file, which is how fixed findings leave it.
 * Pro: without a license the action is marked "(Pro)" and opens the license dialog; the license is asked again when it
 * runs.
 */
class SaveSafetyBaselineAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
        e.presentation.text = ProUpsell.label(MENU_TEXT)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!LicenseCache.checkNow()) {
            ProUpsell.request(ReportExport.UPSELL_BASELINE)
            return
        }
        val root = ReportExport.projectRoot(project)
        if (root == null) {
            ReportExport.notify(project, "The Ansible safety baseline needs a project folder.", NotificationType.WARNING)
            return
        }
        ReportExport.commitDocuments(project)
        ReportExport.runInBackground(project, "Saving the Ansible safety baseline") { indicator ->
            val (text, type) = try {
                val findings = ProjectSafetyScan.scan(project, root, MigrationProNotice.builtVersion(), indicator).findings
                SafetyBaseline.save(root, findings)
                savedMessage(findings.size) to NotificationType.INFORMATION
            } catch (ex: IOException) {
                "The Ansible safety baseline couldn't be saved to ${SafetyBaseline.FILE_NAME}: ${ex.message ?: ex.javaClass.simpleName}" to
                    NotificationType.ERROR
            }
            ReportExport.notify(project, text, type)
        }
    }

    private fun savedMessage(accepted: Int): String {
        val start = "Ansible safety baseline saved to ${SafetyBaseline.FILE_NAME}: "
        return start + when (accepted) {
            0 -> "no findings to accept."
            1 -> "1 finding accepted."
            else -> "$accepted findings accepted."
        }
    }

    private companion object {
        const val MENU_TEXT = "Save Findings as Baseline"
    }
}
