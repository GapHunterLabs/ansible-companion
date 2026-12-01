package dev.gaphunter.ansiblecompanion.completion

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * Completion and Jinja highlighting in the real editor, without a confirmed license (the state the test IDE is in):
 * where the Pro upsell appears, where nothing appears, and that no Pro highlighting leaks. The licensed paths call
 * CheckLicense directly, with no seam to inject a license, so they are not covered here.
 */
class CompletionAndJinjaPlatformTest : BasePlatformTestCase() {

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

    private var n = 0

    private fun complete(path: String, text: String): List<String> {
        val file = myFixture.addFileToProject(path.replace("/web/", "/web${n++}/"), text.replace("<caret>", ""))
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.editor.caretModel.moveToOffset(text.indexOf("<caret>"))
        return myFixture.completeBasic()?.map { it.lookupString }.orEmpty()
    }

    private val tasks = "roles/web/tasks/main.yml"

    private fun hasUpsell(items: List<String>) = items.any { it.startsWith("ansible.builtin") }

    fun `test the upsell appears for every prefix of ansible_builtin`() {
        for (prefix in listOf("a", "ans", "ansible.b", "ansible.builtin", "ansible.builtin.co")) {
            val items = complete(tasks, "- name: copy\n  $prefix<caret>\n")
            assertTrue("no upsell after '$prefix': $items", hasUpsell(items))
        }
    }

    fun `test nothing from the plugin outside a task key`() {
        val cases = mapOf(
            "a parameter of a module" to "- ansible.builtin.copy:\n    <caret>\n",
            "a value" to "- name: <caret>\n",
            "a comment" to "# ansible.<caret>\n- name: x\n",
        )
        for ((what, text) in cases) {
            assertFalse("upsell in $what", hasUpsell(complete(tasks, text)))
        }
    }

    fun `test a yaml file that isn't ansible gets nothing`() {
        val k8s = "apiVersion: v1\nkind: Pod\nmetadata:\n  name: web\nspec:\n  containers:\n    - ansible.b<caret>\n"
        assertFalse(hasUpsell(complete("k8s/pod.yml", k8s)))
        val actions = "name: CI\non: push\njobs:\n  build:\n    steps:\n      - ansible.b<caret>\n"
        assertFalse(hasUpsell(complete(".github/workflows/ci.yml", actions)))
    }

    private fun jinjaAnnotations(path: String, text: String) =
        myFixture.addFileToProject(path, text).let {
            myFixture.configureFromExistingVirtualFile(it.virtualFile)
            myFixture.doHighlighting().filter { info ->
                info.description?.contains("Jinja2") == true ||
                    info.forcedTextAttributesKey?.externalName?.contains("JINJA", ignoreCase = true) == true
            }
        }

    /** Jinja highlighting and its malformed-block warning are Pro: without a license, none of them. */
    fun `test no jinja highlighting or warnings without a license`() {
        val found = jinjaAnnotations(tasks, "- name: greet\n  ansible.builtin.debug:\n    msg: \"{{ user }} and {{ broken\"\n")
        assertEquals(emptyList<Any>(), found.map { it.description ?: it.forcedTextAttributesKey?.externalName })
        assertTrue(found.none { it.severity == HighlightSeverity.WARNING })
    }
}
