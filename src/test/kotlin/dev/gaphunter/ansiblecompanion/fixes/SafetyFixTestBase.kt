package dev.gaphunter.ansiblecompanion.fixes

import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import dev.gaphunter.ansiblecompanion.licensing.ProUpsell
import dev.gaphunter.ansiblecompanion.security.AnsibleSecurityAnnotator
import org.jetbrains.yaml.psi.YAMLSequenceItem
import java.io.File

/**
 * Opens a task file under `roles/web/tasks/` (a path that alone marks it as Ansible), with a license unless a test
 * says otherwise, and records each license dialog a fix asks for instead of opening it.
 */
abstract class SafetyFixTestBase : BasePlatformTestCase() {
    private lateinit var savedLicense: () -> Boolean?
    private lateinit var savedUpsell: (String) -> Unit

    /** The messages of the license dialogs asked for in this test. */
    protected val upsellRequests = mutableListOf<String>()

    override fun setUp() {
        super.setUp()
        savedLicense = ProGate.licenseCheck
        savedUpsell = ProUpsell.request
        ProGate.licenseCheck = { true }
        ProUpsell.request = { upsellRequests += it }
        LicenseCache.reset()
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = savedLicense
            ProUpsell.request = savedUpsell
            LicenseCache.reset()
        } finally {
            super.tearDown()
        }
    }

    protected fun testData(name: String): String = normalized(File("src/test/testData/quickfix/$name").readText())

    protected fun demo(name: String): String = normalized(File("demo/roles/webserver/tasks/$name").readText())

    protected fun open(name: String, text: String) {
        val file = myFixture.addFileToProject("roles/web/tasks/$name", normalized(text))
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
    }

    protected fun caretOn(snippet: String) {
        val offset = myFixture.editor.document.text.indexOf(snippet)
        assertTrue("'$snippet' is not in the file", offset >= 0)
        myFixture.editor.caretModel.moveToOffset(offset)
    }

    protected val text: String get() = myFixture.editor.document.text

    /** The safety fixes offered at the caret, by their menu text, sorted. */
    protected fun safetyFixes(): List<String> =
        myFixture.availableIntentions.map { it.text }.filter { menu -> FIX_TEXTS.any { menu.startsWith(it) } }.sorted()

    protected fun launch(menuText: String) {
        val intention = myFixture.availableIntentions.firstOrNull { it.text == menuText }
        assertNotNull("no '$menuText' at the caret; safety fixes offered: ${safetyFixes()}", intention)
        myFixture.launchAction(intention!!)
    }

    /** The kinds of every safety finding in the open file, sorted, one entry per finding. */
    protected fun findingKinds(): List<String> {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val annotator = AnsibleSecurityAnnotator()
        return PsiTreeUtil.findChildrenOfType(myFixture.file, YAMLSequenceItem::class.java)
            .flatMap { annotator.computeFindings(it)?.second.orEmpty() }
            .map { it.kind }
            .sorted()
    }

    protected fun assertNoSyntaxErrors(why: String) {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        assertFalse("$why: the fixed file has a YAML syntax error:\n$text", PsiTreeUtil.hasErrorElements(myFixture.file))
    }

    private fun normalized(text: String) = text.replace("\r\n", "\n")

    companion object {
        const val FIX_ALL = "Fix all safety findings in this file"

        private val FIX_TEXTS =
            listOf("Add no_log", "Set no_log", "Set validate_certs", "Quote the mode", "Use state: present", "Set mode", FIX_ALL)
    }
}
