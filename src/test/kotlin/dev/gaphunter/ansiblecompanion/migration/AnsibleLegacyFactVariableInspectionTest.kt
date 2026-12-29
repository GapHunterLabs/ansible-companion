package dev.gaphunter.ansiblecompanion.migration

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import java.io.File

/** The migration inspection through the real highlighting pipeline, including its quick fix. */
class AnsibleLegacyFactVariableInspectionTest : BasePlatformTestCase() {

    private val demoFixture = File("demo/roles/webserver/tasks/facts_migration_examples.yml")
    private lateinit var originalLicense: () -> Boolean?
    private lateinit var originalLegacy: () -> Boolean

    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(AnsibleLegacyFactVariableInspection::class.java)
        // The test IDE has no license; the check itself is what these tests cover.
        originalLicense = ProGate.licenseCheck
        originalLegacy = ProGate.legacyCheck
        ProGate.licenseCheck = { true }
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = originalLicense
            ProGate.legacyCheck = originalLegacy
        } finally {
            super.tearDown()
        }
    }

    fun testNothingIsReportedWithoutALicenseOnANewInstallation() {
        ProGate.licenseCheck = { false }
        ProGate.legacyCheck = { false }
        assertEquals(emptyList<HighlightInfo>(), highlights("- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_hostname }}\"\n  when: true\n"))
    }

    fun testAnInstallationThatHadTheCheckKeepsItWithoutALicense() {
        ProGate.licenseCheck = { false }
        ProGate.legacyCheck = { true }
        assertEquals(1, highlights("- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_hostname }}\"\n  when: true\n").size)
    }

    private fun highlights(text: String): List<HighlightInfo> {
        myFixture.configureByText("main.yml", text)
        return myFixture.doHighlighting().filter { it.description?.contains("top-level fact variable") == true }.sortedBy { it.startOffset }
    }

    private fun flaggedNames(text: String): List<String> {
        val infos = highlights(text) // configures the file, so the editor exists only after this call
        val doc = myFixture.editor.document
        return infos.map { doc.getText(com.intellij.openapi.util.TextRange(it.startOffset, it.endOffset)) }
    }

    fun testTheDemoFixtureIsReportedExactlyWhereExpected() {
        assertTrue("fixture not found at ${demoFixture.absolutePath}", demoFixture.isFile)
        val found = flaggedNames(demoFixture.readText())
        assertEquals(
            listOf("ansible_os_family", "ansible_hostname", "ansible_default_ipv4", "ansible_distribution", "ansible_distribution_major_version"),
            found,
        )
    }

    fun testItIsAWeakWarningNotAnError() {
        val info = highlights("- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_hostname }}\"\n  when: true\n").single()
        assertEquals(HighlightSeverity.WEAK_WARNING, info.severity)
    }

    fun `test debug's var is an expression without braces`() {
        for (module in listOf("ansible.builtin.debug", "ansible.legacy.debug", "debug")) {
            assertEquals(module, listOf("ansible_distribution"), flaggedNames("- name: a\n  $module:\n    var: ansible_distribution\n  when: true\n"))
        }
        assertEquals("an expression", listOf("ansible_os_family"), flaggedNames("- name: a\n  ansible.builtin.debug:\n    var: ansible_os_family | lower\n  when: true\n"))
    }

    fun `test a var key that isn't debug's is left alone`() {
        assertEquals("another module", emptyList<String>(), flaggedNames("- name: a\n  community.general.thing:\n    var: ansible_distribution\n  when: true\n"))
        assertEquals("a task keyword", emptyList<String>(), flaggedNames("- name: a\n  ansible.builtin.debug:\n    msg: hi\n  vars:\n    var: ansible_distribution\n  when: true\n"))
        assertEquals("debug's msg is text", emptyList<String>(), flaggedNames("- name: a\n  ansible.builtin.debug:\n    msg: ansible_distribution\n  when: true\n"))
    }

    fun `test the loadavg fact is reported, and ansible_local, which keeps working, is not`() {
        assertEquals(
            listOf("ansible_loadavg"),
            flaggedNames("- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_local.app.port }} {{ ansible_loadavg['1m'] }}\"\n  when: true\n"),
        )
        assertEquals("not a prefix match", emptyList<String>(), flaggedNames("- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_localhost }} {{ ansible_loadavg_x }}\"\n  when: true\n"))
    }

    private fun factWarnings(path: String): Int {
        val file = myFixture.findFileInTempDir(path) ?: myFixture.addFileToProject(path, "web_family: \"{{ ansible_os_family }}\"\n").virtualFile
        myFixture.configureFromExistingVirtualFile(file)
        return myFixture.doHighlighting().count { it.description?.contains("top-level fact variable") == true }
    }

    fun `test a role kept as its own repository is checked, and only with its meta file`() {
        myFixture.addFileToProject("ansible-role-web/meta/main.yml", "galaxy_info:\n  role_name: web\n")
        assertEquals("defaults of a role with meta/main.yml", 1, factWarnings("ansible-role-web/defaults/main.yml"))
        assertEquals("without meta/main.yml", 0, factWarnings("app/defaults/main.yml"))
    }

    fun `test a role's meta file created later makes the files next to it checked`() {
        assertEquals("before the meta file", 0, factWarnings("ansible-role-db/vars/main.yml"))
        myFixture.addFileToProject("ansible-role-db/meta/main.yml", "galaxy_info:\n  role_name: db\n")
        assertEquals("after the meta file", 1, factWarnings("ansible-role-db/vars/main.yml"))
    }

    fun `test a group_vars or host_vars file is checked`() {
        for (path in listOf("group_vars/web.yml", "host_vars/web1.yml", "inventory/group_vars/all.yml", "group_vars/web/main.yml")) {
            val file = myFixture.addFileToProject(path, "web_family: \"{{ ansible_os_family }}\"\n")
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            val found = myFixture.doHighlighting().filter { it.description?.contains("top-level fact variable") == true }
            assertEquals(path, 1, found.size)
        }
    }

    fun testANonAnsibleYamlFileIsLeftAlone() {
        // A Kubernetes-looking file that happens to mention the word: not an Ansible file, nothing reported.
        myFixture.configureByText("deployment.yml", "apiVersion: v1\nkind: ConfigMap\ndata:\n  note: \"{{ ansible_hostname }}\"\n")
        val found = myFixture.doHighlighting().filter { it.description?.contains("top-level fact variable") == true }
        assertTrue(found.toString(), found.isEmpty())
    }

    fun testTheQuickFixRewritesABareWhenExpression() {
        myFixture.configureByText("main.yml", "- name: a\n  ansible.builtin.debug:\n    msg: hi\n  when: ansible_os_family == \"Debian\"\n")
        applyFixAtFirstHit("Replace 'ansible_os_family' with 'ansible_facts.os_family'")
        assertTrue(myFixture.editor.document.text, myFixture.editor.document.text.contains("when: ansible_facts.os_family == \"Debian\""))
    }

    fun testTheQuickFixKeepsTheQuotingOfASingleQuotedString() {
        myFixture.configureByText("main.yml", "- name: a\n  ansible.builtin.debug:\n    msg: '{{ ansible_hostname }}-{{ ansible_hostname }}'\n  when: true\n")
        applyFixAtFirstHit("Replace 'ansible_hostname' with 'ansible_facts.hostname'")
        val text = myFixture.editor.document.text
        // Both uses in the value are rewritten by the one fix, and the YAML quoting is untouched.
        assertTrue(text, text.contains("msg: '{{ ansible_facts.hostname }}-{{ ansible_facts.hostname }}'"))
    }

    fun testTheQuickFixKeepsTheRestOfTheExpression() {
        myFixture.configureByText("main.yml", "- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_default_ipv4.address }}\"\n  when: true\n")
        applyFixAtFirstHit("Replace 'ansible_default_ipv4' with 'ansible_facts.default_ipv4'")
        assertTrue(myFixture.editor.document.text, myFixture.editor.document.text.contains("\"{{ ansible_facts.default_ipv4.address }}\""))
    }

    fun testAfterTheFixNothingIsReportedAnymore() {
        myFixture.configureByText("main.yml", "- name: a\n  ansible.builtin.debug:\n    msg: hi\n  when: ansible_os_family == \"Debian\"\n")
        applyFixAtFirstHit("Replace 'ansible_os_family' with 'ansible_facts.os_family'")
        val left = myFixture.doHighlighting().filter { it.description?.contains("top-level fact variable") == true }
        assertTrue(left.toString(), left.isEmpty())
    }

    private fun applyFixAtFirstHit(intentionName: String) {
        val info = myFixture.doHighlighting().first { it.description?.contains("top-level fact variable") == true }
        myFixture.editor.caretModel.moveToOffset(info.startOffset)
        myFixture.launchAction(myFixture.findSingleIntention(intentionName))
    }
}
