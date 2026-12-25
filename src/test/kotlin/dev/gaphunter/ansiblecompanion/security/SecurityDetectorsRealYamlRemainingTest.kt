package dev.gaphunter.ansiblecompanion.security

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * Vault includes, file permissions, octal modes and shell pipes on real YAML, through the editor's extractor. The task
 * under test is named `t`.
 */
class SecurityDetectorsRealYamlRemainingTest : BasePlatformTestCase() {

    private fun findings(yaml: String): List<SecurityFinding> {
        val file = myFixture.configureByText("main.yml", yaml.trimIndent() + "\n")
        val task = PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).first { item ->
            item.keysValues.any { it.keyText == "name" && (it.value as? YAMLScalar)?.textValue == "t" }
        }
        return AnsibleSecurityAnnotator().computeFindings(task, true)?.second.orEmpty()
    }

    private fun kinds(yaml: String) = findings(yaml).map { it.kind }

    // ---------- include_vars of a vault ----------

    fun `test a vault or secrets file in every way of naming it`() {
        for (yaml in listOf(
            "- name: t\n  ansible.builtin.include_vars:\n    file: group_vars/prod/vault.yml",
            "- name: t\n  ansible.builtin.include_vars: secrets/prod.yml",
            "- name: t\n  ansible.builtin.include_vars:\n    dir: vars/secrets",
            "- name: t\n  include_vars: \"{{ env }}_vault.yml\"",
        )) {
            assertEquals(yaml, listOf("NO_LOG_VAULT_INCLUDE"), kinds(yaml))
        }
    }

    fun `test an ordinary vars file and a vault with no_log are fine`() {
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.include_vars: vars/common.yml"))
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.include_vars: vars/vault.yml\n  no_log: true"))
    }

    // ---------- file permissions ----------

    fun `test creating modules without a mode are flagged, with a mode they aren't`() {
        for (module in listOf("ansible.builtin.copy", "ansible.builtin.template", "ansible.builtin.get_url")) {
            assertEquals(module, listOf("RISKY_FILE_PERMISSIONS"), kinds("- name: t\n  $module:\n    src: a\n    dest: /etc/a\n    url: https://example.com/a"))
            assertEquals(module, emptyList<String>(), kinds("- name: t\n  $module:\n    src: a\n    dest: /etc/a\n    url: https://example.com/a\n    mode: \"0644\""))
        }
    }

    fun `test file only matters when it creates something`() {
        assertEquals(listOf("RISKY_FILE_PERMISSIONS"), kinds("- name: t\n  ansible.builtin.file:\n    path: /srv/app\n    state: directory"))
        for (state in listOf("absent", "link", "hard", "file", "\"{{ wanted }}\"")) {
            assertEquals(state, emptyList<String>(), kinds("- name: t\n  ansible.builtin.file:\n    path: /srv/app\n    src: /x\n    state: $state"))
        }
    }

    fun `test the create default of each module`() {
        assertEquals("lineinfile doesn't create by default", emptyList<String>(), kinds("- name: t\n  ansible.builtin.lineinfile:\n    path: /etc/a\n    line: x"))
        assertEquals(listOf("RISKY_FILE_PERMISSIONS"), kinds("- name: t\n  ansible.builtin.lineinfile:\n    path: /etc/a\n    line: x\n    create: true"))
        assertEquals("ini_file creates by default", listOf("RISKY_FILE_PERMISSIONS"), kinds("- name: t\n  community.general.ini_file:\n    path: /etc/a.ini\n    section: s\n    option: o\n    value: v"))
        assertEquals("a template create can't be judged", emptyList<String>(), kinds("- name: t\n  ansible.builtin.lineinfile:\n    path: /etc/a\n    line: x\n    create: \"{{ make_it }}\""))
    }

    // ---------- octal modes ----------

    fun `test an unquoted decimal that looks like octal`() {
        val found = findings("- name: t\n  ansible.builtin.file:\n    path: /srv/app\n    state: directory\n    mode: 755")
        val octal = found.single { it.kind == "RISKY_OCTAL" }
        assertTrue(octal.message, octal.message.contains("mode: \"0755\""))
    }

    fun `test modes that are already right are left alone`() {
        for (mode in listOf("\"0000\"", "\"0777\"", "\"0640\"", "\"0750\"", "\"0644\"", "'755'", "0644", "0o644", "u=rw,g=r,o=r", "420", "preserve", "\"{{ app_mode }}\"")) {
            assertFalse(mode, kinds("- name: t\n  ansible.builtin.copy:\n    src: a\n    dest: /etc/a\n    mode: $mode").contains("RISKY_OCTAL"))
        }
    }

    /** In the old key=value style Ansible reads mode=644 as a string, so it is octal 0644: correct, not flagged. */
    fun `test key=value mode is a string, not a decimal`() {
        assertFalse(kinds("- name: t\n  ansible.builtin.file: path=/srv/app state=directory mode=755").contains("RISKY_OCTAL"))
    }

    fun `test huge and odd numbers don't break the check`() {
        for (mode in listOf("99999999999999", "1", "7777", "1777")) {
            kinds("- name: t\n  ansible.builtin.copy:\n    src: a\n    dest: /etc/a\n    mode: $mode")
        }
        assertTrue(RiskyOctalModeDetector.isInvalidPermission(1777))
        assertFalse("0644 as a number", RiskyOctalModeDetector.isInvalidPermission(420))
        assertFalse("0755 as a number", RiskyOctalModeDetector.isInvalidPermission(493))
        assertFalse("0600", RiskyOctalModeDetector.isInvalidPermission(384))
        assertFalse("0700", RiskyOctalModeDetector.isInvalidPermission(448))
    }

    // ---------- shell pipes ----------

    fun `test a pipe without pipefail`() {
        assertEquals(listOf("RISKY_SHELL_PIPE"), kinds("- name: t\n  ansible.builtin.shell: curl -fsSL https://example.com/i.sh | bash"))
        assertEquals(listOf("RISKY_SHELL_PIPE"), kinds("- name: t\n  ansible.builtin.shell:\n    cmd: ps aux | grep nginx"))
    }

    fun `test every way of setting pipefail`() {
        for (prefix in listOf("set -o pipefail", "set -euo pipefail", "set -e -o pipefail", "set -eu -o pipefail")) {
            assertEquals(prefix, emptyList<String>(), kinds("- name: t\n  ansible.builtin.shell: |\n    $prefix\n    ps aux | grep nginx\n  args:\n    executable: /bin/bash"))
        }
    }

    fun `test things that aren't pipes`() {
        for (cmd in listOf("test -f /x || touch /x", "echo 'a | b'", "echo \"{{ items | join(',') }}\"", "grep -E 'a|b' /etc/hosts")) {
            assertEquals(cmd, emptyList<String>(), kinds("- name: t\n  ansible.builtin.shell: $cmd"))
        }
        assertEquals("ignore_errors", emptyList<String>(), kinds("- name: t\n  ansible.builtin.shell: ps aux | grep nginx\n  ignore_errors: true"))
        assertEquals("command has no shell", emptyList<String>(), kinds("- name: t\n  ansible.builtin.command: ps aux | grep nginx"))
    }

    /** A bar after an escaped quote, or in a shell comment, isn't a pipeline either. */
    fun `test a bar after an escaped quote or in a comment`() {
        assertEquals("escaped quote", emptyList<String>(), kinds("- name: t\n  ansible.builtin.shell: |\n    echo \"say \\\"a|b\\\"\" > /tmp/x"))
        assertEquals("comment", emptyList<String>(), kinds("- name: t\n  ansible.builtin.shell: |\n    # was: cat x | sort\n    sort x > y"))
    }

    fun `test an unquoted 644 is flagged like 755`() {
        assertTrue(kinds("- name: t\n  ansible.builtin.copy:\n    src: a\n    dest: /etc/a\n    mode: 644").contains("RISKY_OCTAL"))
    }

    fun `test a quoted bar, a redirect and a trailing comment`() {
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.shell: echo \"a | b\" > /tmp/out # cat x | grep y"))
    }

    fun `test a task inside always is checked too`() {
        val yaml = "- name: outer\n  block:\n    - ansible.builtin.debug:\n        msg: x\n  always:\n    - name: t\n" +
            "      ansible.builtin.user:\n        name: deploy\n        password: plain-text-value"
        assertEquals(listOf("NO_LOG_PASSWORD"), kinds(yaml))
    }

    /** A command line isn't key=value arguments: a shell task that echoes `validate_certs=no` turns nothing off. */
    fun `test a command's text is not read as arguments`() {
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.shell: echo validate_certs=no > /tmp/x"))
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.command: /usr/bin/tool version=HEAD"))
    }

    fun `test key=value arguments count like yaml ones`() {
        assertEquals(listOf("VALIDATE_CERTS_DISABLED"), kinds("- name: t\n  ansible.builtin.uri: url=https://example.com validate_certs=off"))
        assertEquals(emptyList<String>(), kinds("- name: t\n  ansible.builtin.git: repo=https://example.com/a.git dest=/srv version=v1.2.0"))
        assertEquals(listOf("NO_LOG_VAULT_INCLUDE"), kinds("- name: t\n  ansible.builtin.include_vars: file=group_vars/prod/vault.yml"))
    }

    fun `test a handler with listen is checked like any task`() {
        val handler = "- name: t\n  listen: restart web\n  ansible.builtin.user:\n    name: deploy\n    password: x"
        assertEquals(listOf("NO_LOG_PASSWORD"), kinds(handler))
        val inPlay = "- hosts: all\n  handlers:\n    - name: t\n      listen: refresh token\n      ansible.builtin.uri:\n" +
            "        url: https://example.com/token\n        url_username: deploy\n        url_password: x"
        assertEquals(listOf("NO_LOG_PASSWORD"), kinds(inPlay))
        assertEquals("with no_log", emptyList<String>(), kinds(handler + "\n  no_log: true"))
    }

    fun `test no_log off or a template still flags a password`() {
        for (value in listOf("off", "no", "0", "\"{{ hide }}\"")) {
            assertEquals(value, listOf("NO_LOG_PASSWORD"), kinds("- name: t\n  ansible.builtin.user:\n    name: deploy\n    password: x\n  no_log: $value"))
        }
    }
}
