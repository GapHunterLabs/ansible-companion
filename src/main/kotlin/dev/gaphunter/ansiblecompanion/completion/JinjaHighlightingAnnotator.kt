package dev.gaphunter.ansiblecompanion.completion

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import dev.gaphunter.ansiblecompanion.detection.AnsibleFileDetector
import dev.gaphunter.ansiblecompanion.detection.AnsiblePsiFiles
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import org.jetbrains.yaml.psi.YAMLScalar

/**
 * Highlights `{{ }}`/`{% %}`/`{# #}` Jinja2 regions inside Ansible YAML
 * scalars (a Pro feature) using
 * [JinjaExpressionDetector]'s pure text scan -- no real Jinja2 engine,
 * no dependency on Python/Ansible being installed.
 *
 * Scans the raw source text of each YAML value (`YAMLScalar`) as a whole,
 * so an expression that runs over several lines of one value is one
 * region; raw text avoids reasoning about YAML's quoting and escaping (a
 * double-quoted scalar's "logical" text and its raw source text differ).
 * Leaves outside a value (keys, comments) are scanned one by one, and
 * every other composite node is skipped, so no text is annotated twice.
 *
 * Registered with `language="yaml"` on the `<annotator>` extension so the
 * platform only ever invokes this for YAML files. Deliberately re-runs
 * [AnsibleFileDetector] directly instead of checking
 * `containingFile.fileType == AnsibleYamlFileType`: confirmed live
 * (2026-07-30) that `AnsibleFileTypeOverrider`'s result and a PSI file's
 * cached `FileType` can disagree for the lifetime of an already-open
 * `FileViewProvider` (the override applies at the `VirtualFile` level;
 * PSI-based consumers can keep seeing the pre-override `FileType`), so
 * FileType identity is not a reliable gate for either this annotator or
 * [AnsibleModuleCompletionContributor].
 */
object AnsibleHighlighting {
    val JINJA_EXPRESSION: TextAttributesKey = TextAttributesKey.createTextAttributesKey(
        "ANSIBLE_JINJA_EXPRESSION",
        DefaultLanguageHighlighterColors.TEMPLATE_LANGUAGE_COLOR,
    )
}

class JinjaHighlightingAnnotator : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        // A YAML value is scanned whole, once: an expression can run over several of its lines (a block scalar, or a
        // plain or quoted one that wraps), and each line is a leaf of its own. Any other leaf (a key, a comment) is
        // scanned on its own, as before; other composite elements are skipped so no text is scanned twice.
        if (element !is YAMLScalar) {
            if (element.firstChild != null || element.parent is YAMLScalar) return
        }
        // Pro: without a license nothing below runs, not even the file check.
        if (!LicenseCache.isLicensedNow()) return
        val file = element.containingFile ?: return
        val virtualFile = file.virtualFile ?: return
        // Same reasoning as AnsibleModuleCompletionContributor: don't trust
        // file.fileType == AnsibleYamlFileType, it can lag behind
        // AnsibleFileTypeOverrider's result for the lifetime of an
        // already-open PSI file. Re-run the same detector directly instead.
        if (!AnsiblePsiFiles.isAnsible(file, virtualFile)) return

        val elementStart = element.textRange.startOffset
        val scan = JinjaExpressionDetector.scan(element.text)

        for (region in scan.regions) {
            holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                .range(TextRange(elementStart + region.range.first, elementStart + region.range.last + 1))
                .textAttributes(AnsibleHighlighting.JINJA_EXPRESSION)
                .create()
        }
        for (issue in scan.issues) {
            holder.newAnnotation(HighlightSeverity.WARNING, issue.message)
                .range(TextRange(elementStart + issue.offset, (elementStart + issue.offset + 2).coerceAtMost(element.textRange.endOffset)))
                .create()
        }
    }
}
