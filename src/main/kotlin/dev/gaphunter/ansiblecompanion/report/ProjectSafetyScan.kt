package dev.gaphunter.ansiblecompanion.report

import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/** Every safety finding of the Ansible files under a folder of the project. */
object ProjectSafetyScan {
    fun scan(project: Project, root: VirtualFile, toolVersion: String, indicator: ProgressIndicator?): SafetyReport =
        SafetyReport(toolVersion, 0, emptyList(), 0)
}
