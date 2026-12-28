package dev.gaphunter.ansiblecompanion.detection

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile

/**
 * Whether an open YAML file is Ansible, for the annotators, the migration inspection and completion, which ask for
 * every YAML item or leaf they visit. They read the real [VirtualFile]'s path and the file's text instead of the file
 * type: `AnsibleFileTypeOverrider`'s result and an already-open PSI file's cached file type can disagree.
 */
object AnsiblePsiFiles {
    /** The content decision. Replaceable so a test can count how often it runs. */
    @Volatile
    internal var decide: (path: String, content: CharSequence) -> Boolean =
        { path, content -> AnsibleFileDetector.looksLikeAnsible(path, content.toString()) }

    fun isAnsible(file: PsiFile, virtualFile: VirtualFile): Boolean {
        val path = virtualFile.path
        if (AnsibleFileDetector.pathAloneSignalsAnsible(path)) return true
        return decide(path, file.text)
    }
}
