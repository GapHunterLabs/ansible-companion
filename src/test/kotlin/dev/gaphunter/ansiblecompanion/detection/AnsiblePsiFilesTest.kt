package dev.gaphunter.ansiblecompanion.detection

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import dev.gaphunter.ansiblecompanion.migration.AnsibleLegacyFactVariableInspection
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Whether a file is Ansible is decided once per version of the file, not once per task or leaf: the annotators, the
 * migration inspection and completion all ask for every element they visit. An edit or a rename that changes the
 * answer is seen at once.
 */
class AnsiblePsiFilesTest : BasePlatformTestCase() {
    private lateinit var savedDecide: (String, CharSequence) -> Boolean
    private lateinit var savedLicense: () -> Boolean?
    private val decisions = AtomicInteger()

    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(AnsibleLegacyFactVariableInspection::class.java)
        savedDecide = AnsiblePsiFiles.decide
        val real = savedDecide
        AnsiblePsiFiles.decide = { path, content ->
            decisions.incrementAndGet()
            real(path, content)
        }
        // Licensed, so every consumer runs: the safety checks, Jinja highlighting and the migration inspection.
        savedLicense = ProGate.licenseCheck
        ProGate.licenseCheck = { true }
        LicenseCache.reset()
    }

    override fun tearDown() {
        try {
            AnsiblePsiFiles.decide = savedDecide
            ProGate.licenseCheck = savedLicense
            LicenseCache.reset()
        } finally {
            super.tearDown()
        }
    }

    /** A play in a folder that says nothing, so only its content makes it Ansible. */
    private fun play(tasks: Int) = buildString {
        append("- hosts: all\n  tasks:\n")
        repeat(tasks) {
            append("    - name: task $it\n      ansible.builtin.debug:\n        msg: \"{{ ansible_hostname }} {{ item_$it }}\"\n")
        }
    }

    fun `test the content is read once per version of the file, not once per task`() {
        val file = myFixture.addFileToProject("deploy/site.yml", play(50))
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val infos = myFixture.doHighlighting()
        assertTrue("the file was checked as Ansible", infos.any { it.description?.contains("top-level fact variable") == true })
        // In tests the platform sometimes computes a cached value again to check that it is stable: allow a few.
        assertTrue("decided ${decisions.get()} times for one version of a 50-task file", decisions.get() in 1..5)
    }

    private fun passwordWarnings(): Int =
        myFixture.doHighlighting().count { it.description?.contains("CVE-2021-20191") == true }

    fun `test an edit that changes the answer is seen at once`() {
        val ansible = "- hosts: all\n  tasks:\n    - name: Add the deploy user\n      ansible.builtin.user:\n        name: deploy\n        password: \"{{ h }}\"\n"
        // The same password under a list that neither its folder nor its content makes Ansible.
        val notAnsible = "- user:\n    name: deploy\n    password: secret\n"
        val file = myFixture.addFileToProject("deploy/users.yml", ansible)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        assertEquals("Ansible at first", 1, passwordWarnings())

        replaceText(notAnsible)
        assertEquals("no longer Ansible after the edit", 0, passwordWarnings())

        replaceText(ansible)
        assertEquals("Ansible again after the second edit", 1, passwordWarnings())
    }

    private fun replaceText(text: String) {
        WriteCommandAction.runWriteCommandAction(project, Runnable { myFixture.editor.document.setText(text) })
        PsiDocumentManager.getInstance(project).commitAllDocuments()
    }

    fun `test a rename that changes the answer is seen at once`() {
        // A Compose service named hosts that is also a valid inventory: its name decides which one it is.
        val content = "services:\n  hosts:\n    build:\n      context: .\n    environment:\n      LOG_LEVEL: info\n"
        val virtualFile = myFixture.addFileToProject("stack/stack.yml", content).virtualFile
        val composePath = virtualFile.path.substringBeforeLast('/') + "/compose.yml"
        val beforeRename = AnsibleFileDetector.looksLikeAnsible(virtualFile.path, content)
        val afterRename = AnsibleFileDetector.looksLikeAnsible(composePath, content)
        assertTrue("precondition: the name decides for this content", beforeRename != afterRename)

        val psiBefore = PsiManager.getInstance(project).findFile(virtualFile)!!
        assertEquals(beforeRename, AnsiblePsiFiles.isAnsible(psiBefore, virtualFile))

        WriteAction.runAndWait<IOException> { virtualFile.rename(this, "compose.yml") }
        assertEquals(composePath, virtualFile.path)
        val psiAfter = PsiManager.getInstance(project).findFile(virtualFile)!!
        assertEquals("decided again for the new name", afterRename, AnsiblePsiFiles.isAnsible(psiAfter, virtualFile))
    }

    fun `test a path that signals Ansible never reads the content`() {
        val file = myFixture.addFileToProject("roles/web/tasks/main.yml", "- name: a\n  ansible.builtin.debug:\n    msg: hi\n")
        assertTrue(AnsiblePsiFiles.isAnsible(file, file.virtualFile))
        assertEquals(0, decisions.get())
    }

    fun `test a file that isn't YAML is never Ansible`() {
        val file = myFixture.addFileToProject("deploy/site.txt", "- hosts: all\n  tasks: []\n")
        assertFalse(AnsiblePsiFiles.isAnsible(file, file.virtualFile))
    }
}
