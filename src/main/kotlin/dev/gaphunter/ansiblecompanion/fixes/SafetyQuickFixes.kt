package dev.gaphunter.ansiblecompanion.fixes

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.util.PsiTreeUtil
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProUpsell
import dev.gaphunter.ansiblecompanion.security.AnsibleSecurityAnnotator
import org.jetbrains.yaml.psi.YAMLSequenceItem

private const val UPSELL = "Quick fixes for the Ansible safety checks are part of Ansible Companion Pro."

private const val FAMILY = "Fix an Ansible safety finding"

/**
 * The fixes are Pro. The license is asked when a fix runs, not only when the menu is built: without one, nothing is
 * changed and the license dialog opens. Neither intention starts in a write action, so the free path never makes an
 * undo step, and neither has a preview, which would run the fix to draw it.
 */
internal abstract class ProSafetyIntention(protected val menuText: String) : IntentionAction {
    override fun getText(): String = ProUpsell.label(menuText)

    override fun getFamilyName(): String = FAMILY

    override fun startInWriteAction(): Boolean = false

    override fun generatePreview(project: Project, editor: Editor, file: PsiFile): IntentionPreviewInfo = IntentionPreviewInfo.EMPTY

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        if (!LicenseCache.checkNow()) {
            ProUpsell.request(UPSELL)
            return
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val (target, edits) = editsToMake() ?: return
        if (edits.isEmpty()) return
        WriteCommandAction.runWriteCommandAction(project, menuText, null, Runnable { apply(project, target, edits) }, target)
    }

    /** The file to change and the edits to make in it, read from the PSI as it is now. */
    protected abstract fun editsToMake(): Pair<PsiFile, List<TextEdit>>?

    private fun apply(project: Project, file: PsiFile, edits: List<TextEdit>) {
        val documents = PsiDocumentManager.getInstance(project)
        val document = documents.getDocument(file) ?: return
        val ordered = TextEdits.inApplyOrder(edits)
        if (ordered.any { it.end > document.textLength }) return
        for (edit in ordered) {
            if (edit.start == edit.end) {
                document.insertString(edit.start, edit.replacement)
            } else {
                document.replaceString(edit.start, edit.end, edit.replacement)
            }
        }
        documents.commitDocument(document)
    }
}

/**
 * One fix for one finding of one task, named by its menu text (a finding can offer more than one, such as two modes).
 * It is planned again when it runs, from the task as it is then.
 */
internal class SafetyQuickFix(item: YAMLSequenceItem, private val kind: String, menuText: String) : ProSafetyIntention(menuText) {
    private val task = SmartPointerManager.createPointer(item)

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean = task.element != null

    override fun editsToMake(): Pair<PsiFile, List<TextEdit>>? {
        val item = task.element ?: return null
        val stillFound = AnsibleSecurityAnnotator().computeFindings(item)?.second.orEmpty().any { it.kind == kind }
        if (!stillFound) return null
        val fix = SafetyFixPlanner.fixesFor(item, kind).firstOrNull { it.text == menuText } ?: return null
        return item.containingFile to fix.edits
    }
}

/** Every fix of every finding in the file, planned from one reading of it and applied as one undo step. */
internal class FixAllSafetyFindingsInFile(file: PsiFile) : ProSafetyIntention(TEXT) {
    private val target = SmartPointerManager.createPointer(file)

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean = target.element != null

    override fun editsToMake(): Pair<PsiFile, List<TextEdit>>? {
        val file = target.element ?: return null
        return file to editsIn(file)
    }

    companion object {
        const val TEXT = "Fix all safety findings in this file"

        fun editsIn(file: PsiFile): List<TextEdit> {
            val annotator = AnsibleSecurityAnnotator()
            return PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).flatMap { item ->
                annotator.computeFindings(item)?.second.orEmpty().mapNotNull { SafetyFixPlanner.plan(item, it.kind) }.flatMap { it.edits }
            }
        }
    }
}
