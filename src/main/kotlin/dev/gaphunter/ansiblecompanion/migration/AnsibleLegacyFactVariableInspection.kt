package dev.gaphunter.ansiblecompanion.migration

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import dev.gaphunter.ansiblecompanion.detection.AnsiblePsiFiles
import dev.gaphunter.ansiblecompanion.detection.YamlScalarText
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.MigrationProNotice
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLQuotedText
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequence
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * Reports gathered facts used as top-level variables (`ansible_os_family`),
 * which ansible-core 2.20 deprecates and 2.24 stops injecting -- see
 * [LegacyFactVariableDetector] for what counts and why. A weak warning with a
 * quick fix, so a playbook can be migrated in a few keystrokes before the
 * default flips. Ansible Companion Pro since 2026.6.0; an installation that
 * had it before keeps it (see [dev.gaphunter.ansiblecompanion.licensing.LegacyFreeFeatures]).
 * Without either, the editor shows nothing and [MigrationProNotice] says once
 * per project and version that the check exists.
 *
 * An inspection rather than an annotator so it can be turned off, have its
 * severity changed, or be suppressed like any other, and so "fix all in file"
 * works.
 */
class AnsibleLegacyFactVariableInspection : LocalInspectionTool() {

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        // Asked once per highlighting pass of a file, not once per scalar, and the license through the shared cache.
        if (ProGate.allowsMovedFeaturesCached()) return reportingVisitor(holder)
        // Without a license nothing shows in the editor. In the editor only, and until this project has had it for
        // this version, the first deprecated variable found shows one notice instead. It waits for a definite no: while
        // the IDE starts, the license service hasn't answered yet, and whoever has a license must not be offered one.
        val project = holder.project
        if (!isOnTheFly || !LicenseCache.knownUnlicensed() || MigrationProNotice.alreadyShown(project)) {
            return PsiElementVisitor.EMPTY_VISITOR
        }
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is YAMLScalar) return
                val hit = hitsIn(element).firstOrNull() ?: return
                MigrationProNotice.showOnce(project, hit.variable)
            }
        }
    }

    private fun reportingVisitor(holder: ProblemsHolder): PsiElementVisitor =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is YAMLScalar) return
                for (hit in hitsIn(element)) {
                    holder.registerProblem(
                        element,
                        "'${hit.variable}' is injected as a top-level fact variable, which ansible-core 2.20 deprecates " +
                            "(INJECT_FACTS_AS_VARS defaults to False in 2.24). Use '${hit.replacement}'.",
                        ProblemHighlightType.WEAK_WARNING,
                        TextRange(hit.start, hit.end),
                        ReplaceWithAnsibleFactsFix(hit.variable),
                    )
                }
            }
        }

    private class ReplaceWithAnsibleFactsFix(private val variable: String) : LocalQuickFix {
        private val replacement = "ansible_facts." + variable.removePrefix("ansible_")

        override fun getFamilyName(): String = "Use ansible_facts instead of an injected fact variable"

        override fun getName(): String = "Replace '$variable' with '$replacement'"

        /**
         * Re-reads the scalar and replaces every use of this variable in it, so applying the fix for
         * one occurrence and then another (or "fix all in file") never works from stale offsets.
         */
        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val scalar = descriptor.psiElement as? YAMLScalar ?: return
            val document = PsiDocumentManager.getInstance(project).getDocument(scalar.containingFile) ?: return
            val base = scalar.textRange.startOffset
            for (hit in hitsIn(scalar).filter { it.variable == variable }.sortedByDescending { it.start }) {
                document.replaceString(base + hit.start, base + hit.end, hit.replacement)
            }
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
    }

    companion object {
        /** Legacy fact variables in [scalar], as ranges relative to the scalar element (quotes included in the offsets). */
        fun hitsIn(scalar: YAMLScalar): List<LegacyFactHit> {
            val written = scalar.text
            if (!written.contains("ansible_")) return emptyList()
            val file = scalar.containingFile ?: return emptyList()
            val virtualFile = file.virtualFile ?: file.originalFile.virtualFile ?: return emptyList()
            if (!AnsiblePsiFiles.isAnsible(file, virtualFile)) return emptyList()
            // The text of the scalar comes after its anchor and its tag, which hold no expression.
            val start = YamlScalarText.startOffset(scalar) - scalar.textRange.startOffset
            val raw = written.substring(start)
            val quoted = scalar is YAMLQuotedText && raw.length >= 2
            val inner = if (quoted) raw.substring(1, raw.length - 1) else raw
            val shift = start + if (quoted) 1 else 0
            return LegacyFactVariableDetector.find(inner, isBareExpression(scalar))
                .map { LegacyFactHit(it.start + shift, it.end + shift, it.variable) }
        }

        private fun isBareExpression(scalar: YAMLScalar): Boolean {
            val parent = scalar.parent
            val key = when (parent) {
                is YAMLKeyValue -> parent.keyText
                is YAMLSequenceItem -> ((parent.parent as? YAMLSequence)?.parent as? YAMLKeyValue)?.keyText
                else -> null
            }
            if (key in LegacyFactVariableDetector.BARE_EXPRESSION_KEYS) return true
            // debug's `var`: the scalar's key-value sits in the mapping that is the debug module's value.
            if (parent !is YAMLKeyValue || key != "var") return false
            return (parent.parentMapping?.parent as? YAMLKeyValue)?.keyText in LegacyFactVariableDetector.DEBUG_MODULES
        }
    }
}
