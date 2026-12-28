package dev.gaphunter.ansiblecompanion.security

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.PsiElement
import dev.gaphunter.ansiblecompanion.detection.AnsibleFileDetector
import dev.gaphunter.ansiblecompanion.detection.AnsiblePsiFiles
import dev.gaphunter.ansiblecompanion.fixes.FixAllSafetyFindingsInFile
import dev.gaphunter.ansiblecompanion.fixes.SafetyFixPlanner
import dev.gaphunter.ansiblecompanion.fixes.SafetyQuickFix
import org.jetbrains.yaml.psi.YAMLDocument
import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLSequence
import org.jetbrains.yaml.psi.YAMLSequenceItem

private val TASK_LIST_OWNER_KEYS = setOf("tasks", "handlers", "pre_tasks", "post_tasks", "block", "rescue", "always")

/**
 * Free, with no license: static secret/permission hygiene checks on
 * task-shaped YAML sequence items -- secret exposure
 * ([NoLogPasswordDetector], [NoLogVaultIncludeDetector],
 * [ValidateCertsDetector]) and file/shell hygiene
 * ([RiskyFilePermissionsDetector], [RiskyOctalModeDetector],
 * [RiskyShellPipeDetector]), plus the rest of ansible-lint's `safety`
 * profile ([PackageLatestDetector], [LatestVersionDetector],
 * [AvoidImplicitCopyContentDetector]).
 *
 * A finding with a fix ([SafetyFixPlanner.fixesFor]) carries it, and once per task "Fix all safety findings in this
 * file" if Fix all fixes it. The fixes are Pro: without a license they are marked "(Pro)" and open the license dialog.
 *
 * Registered `language="yaml"`, same as `JinjaHighlightingAnnotator`.
 * Re-verifies [AnsibleFileDetector] directly against the real
 * `VirtualFile` on every invocation instead of trusting a cached
 * `FileType` -- same reasoning already documented twice in
 * `KNOWN_ISSUES.md` (Rounds 1/3): `AnsibleFileTypeOverrider`'s result
 * and a PSI file's own cached FileType can disagree for the lifetime of
 * an already-open file.
 */
class AnsibleSecurityAnnotator : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        val sequenceItem = element as? YAMLSequenceItem ?: return

        val file = element.containingFile ?: return
        val virtualFile = file.virtualFile ?: return
        if (!AnsiblePsiFiles.isAnsible(file, virtualFile)) return

        // Free with no license check: detection is free, the fixes and the project-wide tools are Pro.
        val (anchor, findings) = computeFindings(sequenceItem) ?: return
        var fixAllOffered = false
        for (finding in findings) {
            var annotation = holder.newAnnotation(HighlightSeverity.WARNING, finding.message).range(anchor.textRange)
            for (fix in SafetyFixPlanner.fixesFor(sequenceItem, finding.kind)) {
                annotation = annotation.withFix(SafetyQuickFix(sequenceItem, finding.kind, fix.text))
            }
            // Once per task (two fixable findings on one task would list it twice), and only on a finding Fix all
            // fixes: it never picks a mode.
            if (!fixAllOffered && SafetyFixPlanner.plan(sequenceItem, finding.kind) != null) {
                annotation = annotation.withFix(FixAllSafetyFindingsInFile(file))
                fixAllOffered = true
            }
            annotation.create()
        }
    }

    /**
     * Everything `annotate()` does except the file check and the
     * `AnnotationHolder` calls -- split out so tests can exercise the
     * real task-positioning + extraction + detector pipeline against
     * real PSI without a real `AnnotationHolder` (only obtainable from
     * a live highlighting pass).
     */
    fun computeFindings(sequenceItem: YAMLSequenceItem): Pair<PsiElement, List<SecurityFinding>>? {
        if (!isTaskPositioned(sequenceItem)) return null

        val task = AnsibleTaskExtractor.extract(sequenceItem)
        val moduleName = task.moduleName ?: return null
        val noLogInherited by lazy { AnsibleTaskExtractor.resolveNoLogInherited(sequenceItem) }

        val findings = listOfNotNull(
            NoLogPasswordDetector.check(task, noLogInherited),
            NoLogVaultIncludeDetector.check(task, noLogInherited),
            ValidateCertsDetector.check(task, noLogInherited),
            RiskyFilePermissionsDetector.check(task, noLogInherited),
            RiskyOctalModeDetector.check(task, noLogInherited),
            RiskyShellPipeDetector.check(task, noLogInherited),
            PackageLatestDetector.check(task, noLogInherited),
            LatestVersionDetector.check(task, noLogInherited),
            AvoidImplicitCopyContentDetector.check(task, noLogInherited),
        )
        if (findings.isEmpty()) return null

        val anchor = sequenceItem.keysValues.first { it.keyText == moduleName }.key ?: return null
        return anchor to findings
    }

    /**
     * A [sequenceItem] is task-positioned if its enclosing sequence is
     * the value of a recognized task-list key (`tasks:`/`handlers:`/
     * `pre_tasks:`/`post_tasks:`/`block:`/`rescue:`/`always:`), or if
     * the sequence is the whole document and the item isn't a play.
     *
     * A top-level list is a list of tasks in a role's `tasks/main.yml`
     * and `handlers/main.yml`, and in any task file a playbook includes,
     * wherever it sits (`include_tasks: common.yml` next to the
     * playbook). It is a list of plays in a playbook. The item's own keys
     * tell them apart, the way Ansible does: a play has `hosts` or
     * imports a playbook ([AnsibleTaskKeywords.PLAY_KEYS]), a task has
     * neither. The folder doesn't decide it: a playbook may sit below a
     * folder named `tasks`, and a task file outside one.
     * [AnsibleFileDetector] has already decided the file is Ansible.
     *
     * A task is a mapping. An item whose value is a list or a scalar
     * isn't one, and is ruled out first: [YAMLSequenceItem.getKeysValues]
     * reads the first mapping anywhere below the item, so the outer item
     * of `- - name: x` would otherwise show the inner item's keys.
     */
    internal fun isTaskPositioned(sequenceItem: YAMLSequenceItem): Boolean {
        if (sequenceItem.value !is YAMLMapping) return false
        val sequence = sequenceItem.parent as? YAMLSequence ?: return false
        val owningKeyValue = sequence.parent as? YAMLKeyValue
        if (owningKeyValue != null) return owningKeyValue.keyText in TASK_LIST_OWNER_KEYS
        if (sequence.parent !is YAMLDocument) return false
        return sequenceItem.keysValues.none { it.keyText in AnsibleTaskKeywords.PLAY_KEYS }
    }
}
