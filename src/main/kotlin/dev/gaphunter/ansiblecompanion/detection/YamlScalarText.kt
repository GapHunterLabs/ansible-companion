package dev.gaphunter.ansiblecompanion.detection

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.yaml.YAMLLanguage
import org.jetbrains.yaml.YAMLTokenTypes
import org.jetbrains.yaml.psi.YAMLAnchor
import org.jetbrains.yaml.psi.YAMLCompoundValue
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLQuotedText
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequence
import org.jetbrains.yaml.psi.YAMLValue

/**
 * The text of a scalar without its anchor and its tag (`&name`, `!!str`), which the PSI counts as part of the scalar.
 * They come before the text, in either order, and aren't part of the value: another task may use the anchor.
 */
internal object YamlScalarText {

    /**
     * [value] without the wrapper the PSI puts around a scalar written on the line below its anchor
     * (`state: &name` and then `latest`), which is neither a scalar, a mapping nor a sequence.
     */
    fun unwrap(value: YAMLValue?): YAMLValue? {
        if (value !is YAMLCompoundValue || value is YAMLMapping || value is YAMLSequence || value is YAMLScalar) return value
        return PsiTreeUtil.getChildrenOfTypeAsList(value, YAMLValue::class.java).singleOrNull() ?: value
    }

    /** Where the text of [scalar] starts in its file, its opening quote or its `|` included, after the anchor and the tag. */
    fun startOffset(scalar: YAMLScalar): Int {
        val end = scalar.textRange.endOffset
        var leaf: PsiElement? = PsiTreeUtil.firstChild(scalar)
        while (leaf != null && leaf.textRange.startOffset < end) {
            val property = leaf.text.isBlank() || leaf is PsiComment || leaf.node.elementType == YAMLTokenTypes.TAG ||
                PsiTreeUtil.getParentOfType(leaf, YAMLAnchor::class.java, false) != null
            if (!property) return leaf.textRange.startOffset
            leaf = PsiTreeUtil.nextLeaf(leaf)
        }
        return scalar.textRange.startOffset
    }

    /**
     * The value of [scalar] as YAML reads it. The IDE's own [YAMLScalar.getTextValue] gets one case wrong, seen in
     * IntelliJ IDEA 2025.2.6.2: for a text in quotes after an anchor it counts the anchor as part of it (`&name "text"`
     * gives `name "text`) and reads single quotes by the rules of double ones. The text in quotes is read again there
     * without what comes before it.
     */
    fun valueOf(scalar: YAMLScalar): String {
        if (scalar !is YAMLQuotedText) return scalar.textValue
        val quote = startOffset(scalar) - scalar.textRange.startOffset
        if (quote == 0) return scalar.textValue
        val alone = PsiFileFactory.getInstance(scalar.project)
            .createFileFromText("value.yml", YAMLLanguage.INSTANCE, "key: " + scalar.text.substring(quote), false, true)
        return PsiTreeUtil.findChildOfType(alone, YAMLQuotedText::class.java)?.textValue ?: scalar.textValue
    }
}
