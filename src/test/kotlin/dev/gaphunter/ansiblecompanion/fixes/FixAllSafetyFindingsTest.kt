package dev.gaphunter.ansiblecompanion.fixes

/**
 * "Fix all safety findings in this file", with a license: every finding that has a fix is fixed in one go, and the
 * findings without one are left as they are, on the two demo fixtures and on the shapes where two fixes meet.
 */
class FixAllSafetyFindingsTest : SafetyFixTestBase() {

    fun `test the security fixture keeps only the findings that have no fix`() {
        open("security_examples.yml", demo("security_examples.yml"))
        caretOn("ansible.builtin.user")
        launch(FIX_ALL)
        assertEquals(testData("fixall_security_examples.after.yml"), text)
        assertNoSyntaxErrors("security fixture")
        assertEquals(listOf("RISKY_FILE_PERMISSIONS", "RISKY_SHELL_PIPE"), findingKinds())
    }

    fun `test the safety fixture keeps only the findings that have no fix`() {
        open("safety_examples.yml", demo("safety_examples.yml"))
        caretOn("ansible.builtin.yum")
        launch(FIX_ALL)
        assertEquals(testData("fixall_safety_examples.after.yml"), text)
        assertNoSyntaxErrors("safety fixture")
        assertEquals(listOf("AVOID_IMPLICIT_COPY_CONTENT", "AVOID_IMPLICIT_COPY_CONTENT", "LATEST_VERSION"), findingKinds())
    }

    fun `test two fixes on one task both apply, the new line after the changed value`() {
        open("fixall_adjacent.yml", testData("fixall_adjacent.before.yml"))
        caretOn("ansible.builtin.get_url")
        assertEquals(listOf("Add no_log: true", FIX_ALL, "Set validate_certs: true"), safetyFixes())
        launch(FIX_ALL)
        assertEquals(testData("fixall_adjacent.after.yml"), text)
        assertNoSyntaxErrors("adjacent fixes")
        assertEquals(emptyList<String>(), findingKinds())
    }

    fun `test every task list of a play is reached`() {
        val playbook = """
            - hosts: all
              pre_tasks:
                - name: a
                  ansible.builtin.apt:
                    name: git
                    state: latest
              tasks:
                - name: b
                  block:
                    - name: c
                      ansible.builtin.template:
                        src: a.j2
                        dest: /a
                        mode: 644
              handlers:
                - name: d
                  ansible.builtin.uri:
                    url: https://example.com
                    validate_certs: false

        """.trimIndent()
        open("site.yml", playbook)
        assertEquals(listOf("PACKAGE_LATEST", "RISKY_OCTAL", "VALIDATE_CERTS_DISABLED"), findingKinds())
        caretOn("ansible.builtin.uri")
        launch(FIX_ALL)
        val expected = playbook.replace("state: latest", "state: present").replace("mode: 644", "mode: \"0644\"")
            .replace("validate_certs: false", "validate_certs: true")
        assertEquals(expected, text)
        assertEquals(emptyList<String>(), findingKinds())
    }

    fun `test after fix all nothing is left to offer`() {
        open("nolog_user.yml", testData("nolog_user.before.yml"))
        caretOn("ansible.builtin.user")
        launch(FIX_ALL)
        assertEquals(testData("nolog_user.after.yml"), text)
        caretOn("ansible.builtin.user")
        assertEquals("nothing is left to fix, so nothing is offered", emptyList<String>(), safetyFixes())
    }
}
