package dev.gaphunter.ansiblecompanion.completion

import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * FQCN completion is Pro. The test IDE has no confirmed license (the license facade isn't set up), which is exactly the
 * state of a real IDE while it starts: that has to show the upsell, not the 649 modules.
 */
class CompletionLicenseTest : BasePlatformTestCase() {

    // A single item is inserted on its own and completeBasic() returns null; keep the popup to see what is offered.
    private var savedAutoInsert = true

    override fun setUp() {
        super.setUp()
        val settings = com.intellij.codeInsight.CodeInsightSettings.getInstance()
        savedAutoInsert = settings.AUTOCOMPLETE_ON_CODE_COMPLETION
        settings.AUTOCOMPLETE_ON_CODE_COMPLETION = false
    }

    override fun tearDown() {
        try {
            com.intellij.codeInsight.CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION = savedAutoInsert
        } finally {
            super.tearDown()
        }
    }

    private fun complete(text: String): List<String> {
        val file = myFixture.addFileToProject("roles/web/tasks/main.yml", text.replace("<caret>", ""))
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.editor.caretModel.moveToOffset(text.indexOf("<caret>"))
        return myFixture.completeBasic()?.map { it.lookupString }.orEmpty()
    }

    fun `test the test IDE has no confirmed license`() {
        assertTrue("a release build must not unlock Pro by itself", CheckLicense.isLicensed() != true)
    }

    fun `test without a confirmed license only the upsell is offered`() {
        val items = complete("- name: copy the config\n  ansible.builtin.<caret>\n")
        assertFalse("Pro modules offered without a license: ${items.take(5)}", items.any { it.startsWith("ansible.builtin.copy") })
        assertTrue("no upsell item: $items", items.isNotEmpty())
        assertTrue(items.all { it.startsWith("ansible.builtin") })
        assertTrue("only the upsell, was ${items.size} items", items.size == 1)
    }
}
