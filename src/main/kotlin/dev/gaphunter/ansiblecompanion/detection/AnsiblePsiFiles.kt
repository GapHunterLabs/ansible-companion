package dev.gaphunter.ansiblecompanion.detection

import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager

/**
 * Whether an open YAML file is Ansible, for the annotators, the migration inspection and completion, which ask for
 * every YAML item or leaf they visit. They read the real [VirtualFile]'s path and the file's text instead of the file
 * type: `AnsibleFileTypeOverrider`'s result and an already-open PSI file's cached file type can disagree.
 *
 * The content is read once per version of the file, not once per element: each element used to copy the whole text,
 * which made a long YAML file cost time in proportion to its length times its number of items, for every user.
 */
object AnsiblePsiFiles {
    /** The content decision. Replaceable so a test can count how often it runs. */
    @Volatile
    internal var decide: (path: String, content: CharSequence) -> Boolean = AnsibleFileDetector::looksLikeAnsible

    private val DECISION = Key.create<CachedValue<Decision>>("dev.gaphunter.ansiblecompanion.ansibleDecision")

    fun isAnsible(file: PsiFile, virtualFile: VirtualFile): Boolean {
        val path = virtualFile.path
        if (AnsibleFileDetector.pathAloneSignalsAnsible(path)) return true

        // The provider reads the path when it runs, and holds only the file and its VirtualFile, which stay the same
        // objects across a rename. The platform keeps the first provider and compares later ones with it.
        val provider = CachedValueProvider<Decision> {
            val current = virtualFile.path
            // The file as the dependency: any change to its text decides again.
            CachedValueProvider.Result.create(Decision(current, decide(current, file.viewProvider.contents)), file)
        }
        val manager = CachedValuesManager.getManager(file.project)
        val decision = manager.getCachedValue(file, DECISION, provider, false)
        if (decision.path == path) return decision.ansible

        // A rename or a move changes the path, which the decision also reads, without changing the text.
        file.putUserData(DECISION, null)
        return manager.getCachedValue(file, DECISION, provider, false).ansible
    }

    /** A data class: in tests the platform computes a cached value twice and compares the two. */
    private data class Decision(val path: String, val ansible: Boolean)
}
