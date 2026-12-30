package dev.gaphunter.ansiblecompanion.fixes

/**
 * Each quick fix, with a license, on the YAML shapes it meets: the exact text it leaves (in
 * `src/test/testData/quickfix/`), no syntax error, its finding gone, no new finding, and the fix no longer offered.
 */
class SafetyQuickFixTest : SafetyFixTestBase() {

    private fun assertFix(case: String, caret: String, fix: String, kind: String) {
        open("$case.yml", testData("$case.before.yml"))
        val before = findingKinds()
        assertTrue("$case: precondition, $kind is shown, found $before", kind in before)
        caretOn(caret)
        launch(fix)
        assertEquals(case, testData("$case.after.yml"), text)
        assertNoSyntaxErrors(case)
        assertEquals("$case: only $kind goes away", before - kind, findingKinds())
        caretOn(caret)
        assertFalse("$case: the fix is still offered after it ran", fix in safetyFixes())
        assertTrue("$case: a licensed fix asks for no license", upsellRequests.isEmpty())
    }

    fun `test no_log is added to a task with a password`() =
        assertFix("nolog_user", "ansible.builtin.user", "Add no_log: true", "NO_LOG_PASSWORD")

    fun `test no_log goes after a trailing comment, not into it`() =
        assertFix("nolog_trailing_comment", "community.general.htpasswd", "Add no_log: true", "NO_LOG_PASSWORD")

    fun `test no_log takes the indentation of a task whose module is on the dash line`() =
        assertFix("nolog_module_first", "ansible.builtin.user", "Add no_log: true", "NO_LOG_PASSWORD")

    fun `test no_log false is set to true instead of adding a second key`() =
        assertFix("nolog_existing_false", "community.mysql.mysql_user", "Set no_log: true", "NO_LOG_PASSWORD")

    fun `test no_log goes after a block scalar that ends the task`() =
        assertFix("nolog_block_scalar_last", "ansible.builtin.uri", "Add no_log: true", "NO_LOG_PASSWORD")

    fun `test no_log is added to a vault include written free-form`() =
        assertFix("vault_freeform", "ansible.builtin.include_vars", "Add no_log: true", "NO_LOG_VAULT_INCLUDE")

    fun `test no_log is added under a one-line task`() =
        assertFix("vault_single_line", "ansible.builtin.include_vars", "Add no_log: true", "NO_LOG_VAULT_INCLUDE")

    fun `test no_log goes on the task inside a block, not on the block`() =
        assertFix("nolog_in_block", "community.postgresql.postgresql_user", "Add no_log: true", "NO_LOG_PASSWORD")

    fun `test validate_certs no becomes true and keeps its comment`() =
        assertFix("certs_mapping", "ansible.builtin.get_url", "Set validate_certs: true", "VALIDATE_CERTS_DISABLED")

    fun `test a quoted validate_certs false becomes true`() =
        assertFix("certs_quoted", "ansible.builtin.uri", "Set validate_certs: true", "VALIDATE_CERTS_DISABLED")

    fun `test validate_certs under args is fixed there`() =
        assertFix("certs_args", "ansible.builtin.uri", "Set validate_certs: true", "VALIDATE_CERTS_DISABLED")

    fun `test validate_certs in a key=value module line is fixed in place`() =
        assertFix("certs_freeform", "ansible.builtin.get_url", "Set validate_certs: true", "VALIDATE_CERTS_DISABLED")

    fun `test the value Ansible reads is the one fixed, the inline one over args`() =
        assertFix("certs_inline_wins", "ansible.builtin.get_url", "Set validate_certs: true", "VALIDATE_CERTS_DISABLED")

    fun `test a decimal mode is quoted as the octal it looks like, keeping its comment`() =
        assertFix("octal_mapping", "ansible.builtin.template", "Quote the mode as \"0755\"", "RISKY_OCTAL")

    fun `test a decimal mode under args is quoted there`() =
        assertFix("octal_args", "ansible.builtin.copy", "Quote the mode as \"0600\"", "RISKY_OCTAL")

    fun `test state latest becomes present`() =
        assertFix("latest_mapping", "ansible.builtin.apt", "Use state: present", "PACKAGE_LATEST")

    fun `test state latest in a key=value module line becomes present`() =
        assertFix("latest_freeform", "ansible.builtin.yum", "Use state: present", "PACKAGE_LATEST")

    fun `test a quoted state in any case becomes present`() =
        assertFix("latest_quoted", "ansible.builtin.pip", "Use state: present", "PACKAGE_LATEST")

    fun `test state latest inside a flow mapping becomes present`() =
        assertFix("latest_flow", "ansible.builtin.apt", "Use state: present", "PACKAGE_LATEST")

    fun `test no_log no counts as false and is set to true`() {
        open("nolog_no.yml", "- name: a\n  ansible.builtin.user:\n    name: a\n    password: x\n  no_log: no\n")
        caretOn("ansible.builtin.user")
        launch("Set no_log: true")
        assertEquals("- name: a\n  ansible.builtin.user:\n    name: a\n    password: x\n  no_log: true\n", text)
    }
}
