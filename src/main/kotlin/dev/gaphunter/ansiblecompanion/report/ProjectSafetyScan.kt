package dev.gaphunter.ansiblecompanion.report

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import dev.gaphunter.ansiblecompanion.detection.AnsiblePsiFiles
import dev.gaphunter.ansiblecompanion.security.AnsibleSecurityAnnotator
import dev.gaphunter.ansiblecompanion.security.AnsibleTaskExtractor
import org.jetbrains.yaml.psi.YAMLFile
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * Every safety finding of the Ansible files under a folder of the project, found the way the editor finds them
 * ([AnsibleSecurityAnnotator.computeFindings] on each task) and placed where the editor shows them: the module key.
 *
 * It walks the project's content under the folder, so excluded and ignored folders are left out, and reads no index,
 * so it works while the IDE is indexing. Each file is read in its own read action, so a long scan never holds off an
 * edit for long. A canceled scan throws [com.intellij.openapi.progress.ProcessCanceledException]: it never returns
 * part of the project as if it were all of it.
 */
object ProjectSafetyScan {
    fun scan(project: Project, root: VirtualFile, toolVersion: String, indicator: ProgressIndicator?): SafetyReport {
        val candidates = inReadAction { yamlFilesUnder(project, root, indicator) }
        var checked = 0
        var notYaml = 0
        val findings = mutableListOf<ProjectFinding>()
        for ((index, file) in candidates.withIndex()) {
            checkCanceled(indicator)
            val path = relativePath(root, file)
            indicator?.fraction = index.toDouble() / candidates.size
            indicator?.text2 = path
            val result: FileResult = inReadAction { check(project, file, path) }
            when (result) {
                is FileResult.Checked -> {
                    checked++
                    findings += result.findings
                }
                FileResult.NotYaml -> notYaml++
                FileResult.Skipped -> Unit
            }
        }
        checkCanceled(indicator)
        return SafetyReport(toolVersion, checked, findings.sortedWith(compareBy({ it.path }, { it.line }, { it.column })), notYaml)
    }

    private fun yamlFilesUnder(project: Project, root: VirtualFile, indicator: ProgressIndicator?): List<VirtualFile> {
        val files = mutableListOf<VirtualFile>()
        ProjectFileIndex.getInstance(project).iterateContentUnderDirectory(root) { file ->
            checkCanceled(indicator)
            if (!file.isDirectory && isYamlName(file.name)) files += file
            true
        }
        return files.sortedBy { relativePath(root, it) }
    }

    private fun check(project: Project, file: VirtualFile, path: String): FileResult {
        if (!file.isValid) return FileResult.Skipped
        // Over the IDE's size limit for code insight, or with .yml mapped to another file type, a file has no YAML PSI.
        val psiFile = PsiManager.getInstance(project).findFile(file) as? YAMLFile ?: return FileResult.NotYaml
        if (!AnsiblePsiFiles.isAnsible(psiFile, file)) return FileResult.Skipped
        val text = psiFile.viewProvider.contents
        val annotator = AnsibleSecurityAnnotator()
        val findings = PsiTreeUtil.findChildrenOfType(psiFile, YAMLSequenceItem::class.java).flatMap { item ->
            val (anchor, found) = annotator.computeFindings(item) ?: return@flatMap emptyList()
            val position = StringUtil.offsetToLineColumn(text, anchor.textRange.startOffset)
            val module = AnsibleTaskExtractor.extract(item).moduleName.orEmpty()
            val task = (item.keysValues.firstOrNull { it.keyText == "name" }?.value as? YAMLScalar)?.textValue.orEmpty()
            found.map { ProjectFinding(path, position.line + 1, position.column + 1, it.kind, it.message, module, task) }
        }
        return FileResult.Checked(findings)
    }

    // ReadAction.compute is deprecated from 2026.1 and its replacement doesn't exist in 2024.3; this works in both.
    private fun <T> inReadAction(compute: () -> T): T = ApplicationManager.getApplication().runReadAction(Computable { compute() })

    // The background task's own indicator, and whatever indicator the thread runs under.
    private fun checkCanceled(indicator: ProgressIndicator?) {
        indicator?.checkCanceled()
        ProgressManager.checkCanceled()
    }

    private fun isYamlName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".yml") || lower.endsWith(".yaml")
    }

    // Never an absolute path: the report may be committed or uploaded. Every file comes from under root.
    private fun relativePath(root: VirtualFile, file: VirtualFile): String = VfsUtilCore.getRelativePath(file, root, '/') ?: file.name

    private sealed class FileResult {
        class Checked(val findings: List<ProjectFinding>) : FileResult()

        object NotYaml : FileResult()

        object Skipped : FileResult()
    }
}
