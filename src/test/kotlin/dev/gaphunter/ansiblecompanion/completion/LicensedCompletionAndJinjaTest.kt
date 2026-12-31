package dev.gaphunter.ansiblecompanion.completion

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate

/**
 * Completion and Jinja highlighting with a license, through the same gate the plugin uses, and what a broken license
 * check does to them (nothing Pro).
 */
class LicensedCompletionAndJinjaTest : BasePlatformTestCase() {
    private lateinit var savedLicense: () -> Boolean?
    private var n = 0

    override fun setUp() {
        super.setUp()
        savedLicense = ProGate.licenseCheck
        ProGate.licenseCheck = { true }
        LicenseCache.reset()
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = savedLicense
            LicenseCache.reset()
        } finally {
            super.tearDown()
        }
    }

    private fun open(text: String, path: String = "roles/web${n++}/tasks/main.yml") {
        val file = myFixture.addFileToProject(path, text.replace("<caret>", ""))
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        if ("<caret>" in text) myFixture.editor.caretModel.moveToOffset(text.indexOf("<caret>"))
    }

    private fun complete(text: String): List<String> {
        open(text)
        return myFixture.completeBasic()?.map { it.lookupString }.orEmpty()
    }

    private val fqcns get() = AnsibleModuleIndex.modules.map { it.fqcn }

    fun `test with a license every module of the index is offered`() {
        val items = complete("- name: x\n  ansible.<caret>\n").toSet()
        val missing = fqcns.filter { it.startsWith("ansible.") && it !in items }
        assertEquals("modules missing from the popup", emptyList<String>(), missing)
        assertFalse("no upsell for a licensed user", items.any { it == "ansible.builtin" || it == "ansible." })
    }

    fun `test choosing a module inserts its full name with the caret after it`() {
        open("- name: copy it\n  ansible.builtin.cop<caret>\n")
        val items = myFixture.completeBasic()
        if (items != null) {
            val copy = items.single { it.lookupString == "ansible.builtin.copy" }
            myFixture.lookup.currentItem = copy
            myFixture.finishLookup('\n')
        }
        val text = myFixture.editor.document.text
        assertEquals("- name: copy it\n  ansible.builtin.copy\n", text)
        assertEquals(text.indexOf("ansible.builtin.copy") + "ansible.builtin.copy".length, myFixture.caretOffset)
    }

    fun `test a collection prefix keeps to that collection`() {
        for (prefix in listOf("community.g", "ansible.posix.")) {
            val namespace = if (prefix.startsWith("community")) "community.general." else "ansible.posix."
            val items = complete("- name: x\n  $prefix<caret>\n")
            assertTrue("$prefix: nothing offered", items.isNotEmpty())
            assertEquals(prefix, emptyList<String>(), items.filterNot { it.startsWith(namespace) })
        }
    }

    fun `test a deprecated module is offered struck through, with its note instead of its description`() {
        open("- name: x\n  ansible.builtin.apt<caret>\n")
        val items = myFixture.completeBasic().orEmpty().associateBy { it.lookupString }
        val aptKey = com.intellij.codeInsight.lookup.LookupElementPresentation.renderElement(items.getValue("ansible.builtin.apt_key"))
        assertTrue("apt_key isn't struck through", aptKey.isStrikeout)
        assertEquals("Deprecated: removed in ansible-core 2.25. Use ansible.builtin.deb822_repository.", aptKey.typeText)
        val apt = com.intellij.codeInsight.lookup.LookupElementPresentation.renderElement(items.getValue("ansible.builtin.apt"))
        assertFalse("apt is struck through", apt.isStrikeout)
        assertEquals("Manages apt-packages", apt.typeText)
    }

    fun `test a license check that throws gives the upsell, not the modules`() {
        ProGate.licenseCheck = { throw IllegalStateException("broken") }
        val items = complete("- name: x\n  ansible.builtin.co<caret>\n")
        assertFalse(items.toString(), items.contains("ansible.builtin.copy"))
    }

    fun `test a cancelled check is passed on, not swallowed`() {
        ProGate.licenseCheck = { throw ProcessCanceledException() }
        try {
            ProGate.licensed()
            fail("ProcessCanceledException was swallowed")
        } catch (e: ProcessCanceledException) {
            // the platform needs it
        }
    }

    // ---------- Jinja ----------

    private fun jinja(text: String, path: String = "roles/web${n++}/tasks/main.yml") =
        myFixture.addFileToProject(path, text).let {
            myFixture.configureFromExistingVirtualFile(it.virtualFile)
            val doc = myFixture.editor.document
            myFixture.doHighlighting().filter {
                it.forcedTextAttributesKey == AnsibleHighlighting.JINJA_EXPRESSION || it.description?.contains("Jinja2") == true
            }.map { Triple(it.severity, doc.getText(com.intellij.openapi.util.TextRange(it.startOffset, it.endOffset)), it.description) }
        }

    fun `test an expression is highlighted with a license`() {
        val found = jinja("- name: greet\n  ansible.builtin.debug:\n    msg: \"hi {{ user }}\"\n")
        assertEquals(listOf(Triple(HighlightSeverity.INFORMATION, "{{ user }}", null)), found)
    }

    fun `test an unclosed expression is warned at its opener`() {
        val warnings = jinja("- name: greet\n  ansible.builtin.debug:\n    msg: \"hi {{ user\"\n").filter { it.first == HighlightSeverity.WARNING }
        assertEquals(1, warnings.size)
        assertEquals("{{", warnings.single().second)
    }

    fun `test every line of a block scalar lines up`() {
        val found = jinja("- name: greet\n  ansible.builtin.debug:\n    msg: |\n      first {{ a }}\n      second {% if b %}x{% endif %}\n      third {{ c | default('d') }}\n")
        assertEquals(listOf("{{ a }}", "{% if b %}", "{% endif %}", "{{ c | default('d') }}"), found.map { it.second })
    }

    fun `test a helm style kubernetes file gets nothing even with a license`() {
        val found = jinja("apiVersion: v1\nkind: Service\nmetadata:\n  name: \"{{ .Values.name }}\"\nspec:\n  ports:\n    - port: {{ .Values.port }}\n", "k8s/service.yaml")
        assertEquals(emptyList<Any>(), found)
    }

    fun `test a license check that throws gives no highlighting`() {
        ProGate.licenseCheck = { throw IllegalStateException("broken") }
        LicenseCache.reset()
        assertEquals(emptyList<Any>(), jinja("- name: greet\n  ansible.builtin.debug:\n    msg: \"hi {{ user }}\"\n"))
    }

    /** A license that goes away (a different answer from a different check) is seen at once, not a minute later. */
    fun `test a changed license check isn't hidden by the cache`() {
        val playbook = "- name: greet\n  ansible.builtin.debug:\n    msg: \"hi {{ user }}\"\n"
        assertEquals(1, jinja(playbook).size)
        ProGate.licenseCheck = { false }
        assertEquals(emptyList<Any>(), jinja(playbook))
    }
}
