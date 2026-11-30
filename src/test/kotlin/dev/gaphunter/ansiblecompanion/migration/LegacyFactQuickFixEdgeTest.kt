package dev.gaphunter.ansiblecompanion.migration

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.ProGate

/** The migration quick fix on the YAML shapes the existing tests don't touch: block scalars, condition lists, assert. */
class LegacyFactQuickFixEdgeTest : BasePlatformTestCase() {
    private lateinit var originalLicense: () -> Boolean?

    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(AnsibleLegacyFactVariableInspection::class.java)
        originalLicense = ProGate.licenseCheck
        ProGate.licenseCheck = { true }
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = originalLicense
        } finally {
            super.tearDown()
        }
    }

    private fun flagged(text: String): List<String> {
        myFixture.configureByText("main.yml", text)
        val doc = myFixture.editor.document
        return myFixture.doHighlighting().filter { it.description?.contains("top-level fact variable") == true }
            .sortedBy { it.startOffset }.map { doc.getText(com.intellij.openapi.util.TextRange(it.startOffset, it.endOffset)) }
    }

    private fun fixAll(text: String): String {
        flagged(text)
        repeat(20) {
            val info = myFixture.doHighlighting().firstOrNull { it.description?.contains("top-level fact variable") == true }
                ?: return myFixture.editor.document.text
            myFixture.editor.caretModel.moveToOffset(info.startOffset)
            val intention = myFixture.availableIntentions.first { it.text.startsWith("Replace '") }
            myFixture.launchAction(intention)
        }
        fail("the quick fix left a finding after 20 rounds: ${myFixture.editor.document.text}")
        error("unreachable")
    }

    fun `test a list of when conditions is read and fixed`() {
        val text = "- name: a\n  ansible.builtin.debug:\n    msg: hi\n  when:\n    - ansible_os_family == 'Debian'\n    - ansible_distribution_major_version | int >= 12\n"
        assertEquals(listOf("ansible_os_family", "ansible_distribution_major_version"), flagged(text))
        val fixed = fixAll(text)
        assertTrue(fixed, fixed.contains("- ansible_facts.os_family == 'Debian'"))
        assertTrue(fixed, fixed.contains("- ansible_facts.distribution_major_version | int >= 12"))
    }

    fun `test assert that is a bare expression too`() {
        val text = "- name: a\n  ansible.builtin.assert:\n    that:\n      - ansible_memtotal_mb >= 2048\n"
        assertEquals(listOf("ansible_memtotal_mb"), flagged(text))
        assertTrue(fixAll(text).contains("- ansible_facts.memtotal_mb >= 2048"))
    }

    fun `test a folded block scalar is fixed in place`() {
        val text = "- name: a\n  ansible.builtin.debug:\n    msg: >-\n      host {{ ansible_hostname }}\n      runs {{ ansible_distribution }}\n"
        val fixed = fixAll(text)
        assertTrue(fixed, fixed.contains("host {{ ansible_facts.hostname }}"))
        assertTrue(fixed, fixed.contains("runs {{ ansible_facts.distribution }}"))
        assertTrue("the block indicator stays", fixed.contains("msg: >-\n"))
    }

    fun `test the same fact twice in one value is fixed everywhere`() {
        val fixed = fixAll("- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_hostname }} / {{ ansible_hostname | upper }}\"\n")
        assertTrue(fixed, fixed.contains("\"{{ ansible_facts.hostname }} / {{ ansible_facts.hostname | upper }}\""))
    }

    fun `test a fact in a key name or in plain text is never touched`() {
        assertEquals(emptyList<String>(), flagged("- name: show ansible_hostname in the docs\n  ansible.builtin.debug:\n    msg: plain ansible_os_family text\n"))
    }

    fun `test two different facts in one value are both fixed`() {
        val fixed = fixAll("- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_os_family }} - {{ ansible_architecture }}\"\n")
        assertTrue(fixed, fixed.contains("\"{{ ansible_facts.os_family }} - {{ ansible_facts.architecture }}\""))
    }

    fun `test failed_when and changed_when are bare expressions`() {
        val text = "- name: a\n  ansible.builtin.command: /bin/true\n  failed_when:\n    - ansible_os_family == 'RedHat'\n  changed_when: ansible_hostname != 'x'\n"
        assertEquals(listOf("ansible_os_family", "ansible_hostname"), flagged(text))
    }

    fun `test a fact inside a filter chain keeps the chain`() {
        val fixed = fixAll("- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_mounts | selectattr('mount', 'equalto', '/') | list }}\"\n")
        assertTrue(fixed, fixed.contains("{{ ansible_facts.mounts | selectattr('mount', 'equalto', '/') | list }}"))
    }
}
