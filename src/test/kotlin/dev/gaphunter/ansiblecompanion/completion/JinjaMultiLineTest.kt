package dev.gaphunter.ansiblecompanion.completion

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.util.TextRange
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate

/**
 * A Jinja2 expression may run over several lines of one YAML value, in a block scalar or a plain or quoted one that
 * wraps. It is one expression: highlighted once, and not reported as unterminated on its first line.
 */
class JinjaMultiLineTest : BasePlatformTestCase() {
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

    private fun jinja(value: String): List<Pair<HighlightSeverity, String>> {
        val file = myFixture.addFileToProject("roles/web${n++}/tasks/main.yml", "- name: greet\n  ansible.builtin.debug:\n    $value\n")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val doc = myFixture.editor.document
        return myFixture.doHighlighting()
            .filter { it.forcedTextAttributesKey == AnsibleHighlighting.JINJA_EXPRESSION || it.description?.contains("Jinja2") == true }
            .map { it.severity to doc.getText(TextRange(it.startOffset, it.endOffset)) }
    }

    private fun regions(value: String) = jinja(value).filter { it.first == HighlightSeverity.INFORMATION }.map { it.second }

    private fun warnings(value: String) = jinja(value).filter { it.first == HighlightSeverity.WARNING }.map { it.second }

    fun `test an expression over two lines of a literal block is one expression`() {
        val value = "msg: |\n      {{ a\n         | default('x') }}"
        assertEquals(emptyList<String>(), warnings(value))
        assertEquals(listOf("{{ a\n         | default('x') }}"), regions(value))
    }

    fun `test an expression over two lines of a folded block is one expression`() {
        val value = "msg: >\n      {{ a\n         | default('x') }}"
        assertEquals(emptyList<String>(), warnings(value))
        assertEquals(listOf("{{ a\n         | default('x') }}"), regions(value))
    }

    fun `test a statement closed on the next line is one statement`() {
        val value = "msg: |\n      {% if a\n         %}yes{% endif %}"
        assertEquals(emptyList<String>(), warnings(value))
        assertEquals(listOf("{% if a\n         %}", "{% endif %}"), regions(value))
    }

    fun `test a raw block over several lines isn't reported`() {
        assertEquals(emptyList<String>(), warnings("msg: |\n      {% raw %}\n      {{ x\n      {% endraw %}"))
    }

    fun `test an expression in a plain value that wraps is one expression`() {
        val value = "msg: hi {{ a\n      }}"
        assertEquals(emptyList<String>(), warnings(value))
        assertEquals(listOf("{{ a\n      }}"), regions(value))
    }

    fun `test an expression in a quoted value that wraps is one expression`() {
        val value = "msg: \"hi {{ a\n      }}\""
        assertEquals(emptyList<String>(), warnings(value))
        assertEquals(listOf("{{ a\n      }}"), regions(value))
    }

    fun `test an expression never closed in a block is still reported once, at its opener`() {
        assertEquals(listOf("{{"), warnings("msg: |\n      {{ a\n      b"))
    }

    fun `test a dictionary inside a dictionary isn't reported, on one line or several`() {
        assertEquals(emptyList<String>(), warnings("msg: \"{{ base | combine({'a': {'b': 1}}) }}\""))
        assertEquals(emptyList<String>(), warnings("msg: >-\n      {{ base | combine({\n        'a': {'b': 1}}) }}"))
    }

    fun `test two values are never read as one`() {
        val found = jinja("msg: \"{{ x\"\n    var: \"y }}\"")
        assertEquals(listOf(HighlightSeverity.WARNING to "{{"), found.filter { it.first == HighlightSeverity.WARNING })
        assertTrue(found.toString(), found.none { "\n" in it.second })
    }

    fun `test expressions on separate lines of a block stay separate`() {
        assertEquals(listOf("{{ a }}", "{{ b }}"), regions("msg: |\n      {{ a }}\n      {{ b }}"))
    }

    fun `test an expression on one line of a block is highlighted where it is`() {
        val found = regions("msg: |\n      first\n      x {{ a }} y")
        assertEquals(listOf("{{ a }}"), found)
    }
}
