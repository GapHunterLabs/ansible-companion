package dev.gaphunter.ansiblecompanion.fixes

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager

/**
 * Where a fix would have to guess, none is offered and the warning stays: a templated or empty value, a flow mapping
 * to insert into, a mode that isn't octal, a key=value line that is quoted or spans lines, the value Ansible reads
 * being one the fix can't edit, and the checks that have no fix at all. A fix whose finding is gone by the time it
 * runs changes nothing. The mode fixes have their own tests.
 */
class SafetyQuickFixNegativeTest : SafetyFixTestBase() {

    fun `test a fix whose finding is gone by the time it runs changes nothing`() {
        open("nolog_user.yml", testData("nolog_user.before.yml"))
        caretOn("ansible.builtin.user")
        val fix = myFixture.availableIntentions.first { it.text == "Add no_log: true" }
        val passwordLine = text.lines().first { "password:" in it }
        val start = text.indexOf(passwordLine)
        WriteCommandAction.runWriteCommandAction(project) {
            myFixture.editor.document.deleteString(start, start + passwordLine.length + 1)
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        val edited = text
        assertFalse("precondition, the password and its finding are gone", "NO_LOG_PASSWORD" in findingKinds())
        myFixture.launchAction(fix)
        assertEquals("the task no longer passes a password, so no_log is not added", edited, text)
        assertEquals(emptyList<String>(), upsellRequests)
    }

    private fun assertNoFix(why: String, yaml: String, caret: String, kind: String) {
        open("negative.yml", yaml)
        val kinds = findingKinds()
        assertTrue("$why: precondition, $kind is shown, found $kinds", kind in kinds)
        caretOn(caret)
        assertEquals(why, emptyList<String>(), safetyFixes())
    }

    fun `test a templated no_log is left to its author`() = assertNoFix(
        "templated no_log",
        "- name: a\n  ansible.builtin.user:\n    name: a\n    password: \"{{ pw }}\"\n  no_log: \"{{ hide_secrets }}\"\n",
        "ansible.builtin.user", "NO_LOG_PASSWORD",
    )

    fun `test an empty no_log is not guessed at`() = assertNoFix(
        "empty no_log",
        "- name: a\n  ansible.builtin.user:\n    name: a\n    password: \"{{ pw }}\"\n  no_log:\n",
        "ansible.builtin.user", "NO_LOG_PASSWORD",
    )

    fun `test a task written as a flow mapping gets no inserted line`() = assertNoFix(
        "flow mapping task",
        "- {name: a, ansible.builtin.user: {name: a, password: \"{{ pw }}\"}}\n",
        "ansible.builtin.user", "NO_LOG_PASSWORD",
    )

    fun `test a decimal mode with an 8 or 9 has no octal to quote`() = assertNoFix(
        "mode 680",
        "- name: a\n  ansible.builtin.template:\n    src: a.j2\n    dest: /a\n    mode: 680\n",
        "ansible.builtin.template", "RISKY_OCTAL",
    )

    fun `test a quoted key=value module line is not edited`() = assertNoFix(
        "quoted free-form",
        "- name: a\n  ansible.builtin.get_url: \"url=https://example.com/a dest=/tmp/a validate_certs=no\"\n",
        "ansible.builtin.get_url", "VALIDATE_CERTS_DISABLED",
    )

    fun `test args is not edited when the value Ansible reads is in an uneditable key=value line`() = assertNoFix(
        "free-form wins over args",
        "- name: a\n  ansible.builtin.get_url: \"url=https://example.com/a dest=/tmp/a validate_certs=no\"\n  args:\n    validate_certs: false\n",
        "ansible.builtin.get_url", "VALIDATE_CERTS_DISABLED",
    )

    fun `test a key=value module line that spans lines is not edited`() = assertNoFix(
        "multi-line free-form",
        "- name: a\n  ansible.builtin.yum: name=httpd\n    state=latest\n",
        "ansible.builtin.yum", "PACKAGE_LATEST",
    )

    fun `test a shell pipeline has no fix`() = assertNoFix(
        "shell pipe",
        "- name: a\n  ansible.builtin.shell: cat /var/log/a.log | grep ERROR\n",
        "ansible.builtin.shell", "RISKY_SHELL_PIPE",
    )

    fun `test a git checkout of HEAD has no fix, the commit to pin is unknown`() = assertNoFix(
        "git HEAD",
        "- name: a\n  ansible.builtin.git:\n    repo: https://example.com/a.git\n    dest: /srv/a\n    version: HEAD\n",
        "ansible.builtin.git", "LATEST_VERSION",
    )

    fun `test a dict as copy content has no fix`() = assertNoFix(
        "copy content",
        "- name: a\n  ansible.builtin.copy:\n    content: {a: 1}\n    dest: /a\n    mode: \"0644\"\n",
        "ansible.builtin.copy", "AVOID_IMPLICIT_COPY_CONTENT",
    )
}
