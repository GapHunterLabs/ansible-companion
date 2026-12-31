package dev.gaphunter.ansiblecompanion.security

/**
 * CVE-2021-20191: credentials passed as a password-shaped module
 * argument are disclosed in console/CI logs when `no_log` isn't set.
 * Both the short module name (bundled `ansible.builtin`/well-known
 * collections used without an FQCN, relying on a `collections:` block)
 * and the fully-qualified name are listed -- deliberately small and
 * explicit rather than exhaustive: a missed module is a silent false
 * negative, an over-eager list would be a noisy false positive, and
 * for a security-hygiene check the latter is worse (it erodes trust in
 * every other warning this plugin shows).
 *
 * In `uri` and `get_url` the option is `url_password` and `password` is
 * its alias, so both are listed. The MySQL modules moved from
 * `community.mysql` to `ansible.mysql`, so both names are listed.
 *
 * A database module's `login_password` (the admin account it connects
 * with) isn't flagged on its own: every ansible.mysql and
 * community.postgresql module declares it `no_log=True`, so the module
 * hides it in its own output. A loop item isn't hidden that way:
 * Ansible prints the item of every iteration unless the task sets
 * `no_log` (with `-v` in full, even when `loop_control.label` is set).
 * So `login_password` is flagged, on any module, when a `{{ }}` of its
 * value is the loop item or a path into it (`item.pw`, `item['pw']`,
 * with filters or without). The item used as a key or an argument
 * (`passwords[item]`) isn't a path into it; neither is an expression
 * that does more than read it (`item.a if x else item.b`), which isn't
 * followed.
 */
object NoLogPasswordDetector {
    private val URL_PASSWORD = setOf("url_password", "password")

    private const val LOGIN_PASSWORD = "login_password"

    private val JINJA_EXPRESSION = Regex("""\{\{(.*?)}}""", RegexOption.DOT_MATCHES_ALL)

    private val PASSWORD_SHAPED_PARAMS: Map<String, Set<String>> = mapOf(
        "ansible.builtin.user" to setOf("password"),
        "user" to setOf("password"),
        "community.general.htpasswd" to setOf("password"),
        "htpasswd" to setOf("password"),
        "ansible.mysql.mysql_user" to setOf("password"),
        "community.mysql.mysql_user" to setOf("password"),
        "mysql_user" to setOf("password"),
        "community.postgresql.postgresql_user" to setOf("password"),
        "postgresql_user" to setOf("password"),
        "ansible.builtin.uri" to URL_PASSWORD,
        "uri" to URL_PASSWORD,
        "ansible.builtin.get_url" to URL_PASSWORD,
        "get_url" to URL_PASSWORD,
    )

    fun check(task: AnsibleTask, noLogInherited: Boolean): SecurityFinding? {
        val module = task.moduleName ?: return null
        if (task.hasNoLog || noLogInherited) return null
        // no_log may sit in an alias or a merge that couldn't be read.
        if (!task.readInFull) return null
        val passwordParams = PASSWORD_SHAPED_PARAMS[module]
        if (passwordParams != null && passwordParams.any { it in task.parameters }) {
            return SecurityFinding(
                "NO_LOG_PASSWORD",
                "This task sets a password-shaped argument for '$module' without no_log -- the value may be exposed in console/CI logs (CVE-2021-20191).",
            )
        }
        val loopVariable = task.loopVariable ?: return null
        val loginPassword = task.parameters[LOGIN_PASSWORD] ?: return null
        if (!carriesLoopItem(loginPassword, loopVariable)) return null
        return SecurityFinding(
            "NO_LOG_PASSWORD",
            "'$LOGIN_PASSWORD' comes from the loop item, and Ansible prints each loop item in its output unless the task sets no_log (with -v in full, even when loop_control.label is set).",
        )
    }

    /** True when a `{{ }}` of [value] is [variable] itself or a path into it, filters allowed. */
    private fun carriesLoopItem(value: String, variable: String): Boolean {
        val path = Regex("""^\s*${Regex.escape(variable)}(?:\s*\.\s*\w+|\s*\[[^\]]*])*\s*(?:\|.*)?$""", RegexOption.DOT_MATCHES_ALL)
        return JINJA_EXPRESSION.findAll(value).any { path.matches(it.groupValues[1]) }
    }
}
