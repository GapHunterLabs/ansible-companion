package dev.gaphunter.ansiblecompanion.report

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction

/** Saves the project's current safety findings as the baseline. Red stub: does nothing yet. */
class SaveSafetyBaselineAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) = Unit

    override fun actionPerformed(e: AnActionEvent) = Unit
}
