package dev.gaphunter.ansiblecompanion.security

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * The security checks on real YAML, through the same extractor the editor uses: quoting, Ansible's other spellings of
 * true, the old `key=value` style, `args:`, and tasks inside blocks. Each case is a whole role tasks file; the task under
 * test is named `t`.
 */
class SecurityDetectorsRealYamlTest : BasePlatformTestCase() {

    private fun kinds(yaml: String): List<String> {
        val file = myFixture.configureByText("main.yml", yaml.trimIndent() + "\n")
        val task = PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).first { item ->
            item.keysValues.any { it.keyText == "name" && (it.value as? YAMLScalar)?.textValue == "t" }
        }
        return AnsibleSecurityAnnotator().computeFindings(task, true)?.second.orEmpty().map { it.kind }
    }

    // ---------- no_log and passwords ----------

    fun `test a password without no_log is flagged`() {
        assertEquals(listOf("NO_LOG_PASSWORD"), kinds("""
            - name: t
              ansible.builtin.user:
                name: deploy
                password: "{{ deploy_hash }}"
        """))
    }

    /** Ansible reads all of these as true (yes, on, 1, y, t, true, any case): none of them may leave a false warning. */
    fun `test every spelling of true counts as no_log`() {
        for (value in listOf("true", "True", "TRUE", "yes", "Yes", "on", "1", "y", "t")) {
            assertEquals("no_log: $value", emptyList<String>(), kinds("""
                - name: t
                  ansible.builtin.user:
                    name: deploy
                    password: "{{ deploy_hash }}"
                  no_log: $value
            """))
        }
    }

    fun `test no_log false still flags`() {
        for (value in listOf("false", "no", "off", "0")) {
            assertEquals("no_log: $value", listOf("NO_LOG_PASSWORD"), kinds("""
                - name: t
                  ansible.builtin.user:
                    name: deploy
                    password: "{{ deploy_hash }}"
                  no_log: $value
            """))
        }
    }

    fun `test a password in the old key=value style is flagged`() {
        assertEquals(listOf("NO_LOG_PASSWORD"), kinds("""
            - name: t
              ansible.builtin.user: name=deploy password={{ deploy_hash }}
        """))
    }

    fun `test no_log on the enclosing block covers the task`() {
        assertEquals(emptyList<String>(), kinds("""
            - block:
                - name: t
                  ansible.builtin.user:
                    name: deploy
                    password: "{{ deploy_hash }}"
              no_log: true
        """))
    }

    // ---------- latest versions ----------

    fun `test git HEAD is flagged however it is written`() {
        for (yaml in listOf(
            "- name: t\n  ansible.builtin.git:\n    repo: https://example.com/app.git\n    dest: /srv/app\n    version: HEAD",
            "- name: t\n  ansible.builtin.git:\n    repo: https://example.com/app.git\n    dest: /srv/app\n    version: \"HEAD\"",
            "- name: t\n  ansible.builtin.git: repo=https://example.com/app.git dest=/srv/app version=HEAD",
        )) {
            assertEquals(yaml, listOf("LATEST_VERSION"), kinds(yaml))
        }
    }

    fun `test a pinned git version is fine`() {
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.git:\n    repo: https://example.com/app.git\n    dest: /srv/app\n    version: v1.4.2"))
    }

    fun `test package latest with quoting, case and args`() {
        for (yaml in listOf(
            "- name: t\n  ansible.builtin.apt:\n    name: nginx\n    state: \"latest\"",
            "- name: t\n  ansible.builtin.apt:\n    name: nginx\n    state: LATEST",
            "- name: t\n  ansible.builtin.apt:\n  args:\n    name: nginx\n    state: latest",
        )) {
            assertEquals(yaml, listOf("PACKAGE_LATEST"), kinds(yaml))
        }
    }

    /** `update_only` and `only_upgrade` take any of Ansible's true spellings. */
    fun `test the safeguard accepts every spelling of true`() {
        for (value in listOf("true", "yes", "on", "1", "y", "t", "True")) {
            assertEquals("update_only: $value", emptyList<String>(), kinds("- name: t\n  ansible.builtin.dnf:\n    name: nginx\n    state: latest\n    update_only: $value"))
        }
    }

    // ---------- certificates, permissions, shell, copy ----------

    fun `test validate_certs off in every spelling, and a template is not judged`() {
        for (value in listOf("false", "no", "False", "off", "0")) {
            assertEquals("validate_certs: $value", listOf("VALIDATE_CERTS_DISABLED"),
                kinds("- name: t\n  ansible.builtin.get_url:\n    url: https://example.com/x\n    dest: /tmp/x\n    mode: \"0644\"\n    validate_certs: $value"))
        }
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.get_url:\n    url: https://example.com/x\n    dest: /tmp/x\n    mode: \"0644\"\n    validate_certs: \"{{ verify }}\""))
    }

    fun `test a task inside a block is checked like any other`() {
        assertEquals(listOf("LATEST_VERSION"), kinds("""
            - name: deploy
              block:
                - name: t
                  ansible.builtin.git:
                    repo: https://example.com/app.git
                    dest: /srv/app
                    version: HEAD
              rescue:
                - name: report
                  ansible.builtin.debug:
                    msg: failed
        """))
    }

    fun `test copy content as a block mapping is flagged, as text it isn't`() {
        assertEquals(listOf("AVOID_IMPLICIT_COPY_CONTENT"), kinds("- name: t\n  ansible.builtin.copy:\n    dest: /etc/app.json\n    mode: \"0644\"\n    content:\n      port: 80\n      debug: false"))
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.copy:\n    dest: /etc/app.conf\n    mode: \"0644\"\n    content: |\n      port=80\n      debug=false"))
    }

    fun `test a module that isn't a task module is never judged`() {
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.debug:\n    msg: \"password: {{ pw }} state: latest version: HEAD\""))
    }

    fun `test messages never repeat a value from the task`() {
        val file = myFixture.configureByText("main.yml", "- name: t\n  ansible.builtin.user:\n    name: deploy\n    password: Sup3rS3cret!\n")
        val task = PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).first()
        val messages = AnsibleSecurityAnnotator().computeFindings(task, true)?.second.orEmpty().map { it.message }
        assertTrue(messages.isNotEmpty())
        assertTrue(messages.joinToString(), messages.none { it.contains("Sup3rS3cret") })
    }
}
