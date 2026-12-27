package dev.gaphunter.ansiblecompanion.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class NoLogPasswordDetectorTest {

    private fun task(moduleName: String?, parameters: Map<String, String> = emptyMap(), hasNoLog: Boolean = false) =
        AnsibleTask(moduleName, parameters, hasNoLog, isGroupingConstruct = false)

    @Test
    fun flagsPasswordArgWithoutNoLog() {
        val finding = NoLogPasswordDetector.check(
            task("ansible.builtin.user", mapOf("name" to "bob", "password" to "{{ vault_pw }}")),
            noLogInherited = false,
        )
        assertNotNull(finding)
        assertEquals("NO_LOG_PASSWORD", finding!!.kind)
    }

    @Test
    fun recognizesShortModuleNameToo() {
        val finding = NoLogPasswordDetector.check(
            task("user", mapOf("password" to "{{ vault_pw }}")),
            noLogInherited = false,
        )
        assertNotNull(finding)
    }

    @Test
    fun doesNotFlagWhenNoLogSetOnTaskItself() {
        val finding = NoLogPasswordDetector.check(
            task("ansible.builtin.user", mapOf("password" to "{{ vault_pw }}"), hasNoLog = true),
            noLogInherited = false,
        )
        assertNull(finding)
    }

    @Test
    fun doesNotFlagWhenNoLogInherited() {
        val finding = NoLogPasswordDetector.check(
            task("ansible.builtin.user", mapOf("password" to "{{ vault_pw }}")),
            noLogInherited = true,
        )
        assertNull(finding)
    }

    @Test
    fun doesNotFlagModuleWithoutPasswordArg() {
        val finding = NoLogPasswordDetector.check(
            task("ansible.builtin.user", mapOf("name" to "bob", "state" to "present")),
            noLogInherited = false,
        )
        assertNull(finding)
    }

    @Test
    fun doesNotFlagUnknownModule() {
        val finding = NoLogPasswordDetector.check(
            task("ansible.builtin.copy", mapOf("password" to "irrelevant")),
            noLogInherited = false,
        )
        assertNull(finding)
    }

    /** In `uri` and `get_url` the option is `url_password`; `password` is only its alias. */
    @Test
    fun flagsUrlPasswordAndItsAliasInUriAndGetUrl() {
        for (module in listOf("ansible.builtin.uri", "uri", "ansible.builtin.get_url", "get_url")) {
            assertNotNull(module, NoLogPasswordDetector.check(task(module, mapOf("url_username" to "u", "url_password" to "{{ pw }}")), false))
            assertNotNull("$module, the alias", NoLogPasswordDetector.check(task(module, mapOf("password" to "{{ pw }}")), false))
            assertNull("$module, a user name only", NoLogPasswordDetector.check(task(module, mapOf("url_username" to "u")), false))
            assertNull("$module, no_log", NoLogPasswordDetector.check(task(module, mapOf("url_password" to "x"), hasNoLog = true), false))
        }
    }

    /** htpasswd is a community.general module; there is no ansible.builtin.htpasswd. */
    @Test
    fun flagsHtpasswdUnderItsCollectionName() {
        val args = mapOf("path" to "/etc/nginx/.htpasswd", "name" to "deploy", "password" to "{{ pw }}")
        assertNotNull(NoLogPasswordDetector.check(task("community.general.htpasswd", args), false))
        assertNotNull("the short name", NoLogPasswordDetector.check(task("htpasswd", args), false))
        assertNull("no password", NoLogPasswordDetector.check(task("community.general.htpasswd", args - "password"), false))
    }

    /**
     * A database module's `login_password` (the admin account it connects with) isn't flagged on its own: the module
     * hides it. A task that creates a user with a password is flagged for that password. A `login_password` that comes
     * from the loop item is flagged; see [LoginPasswordLoopTest].
     */
    @Test
    fun aDatabaseLoginPasswordAloneIsNotFlagged() {
        for (module in listOf("community.mysql.mysql_user", "community.postgresql.postgresql_user")) {
            assertNull(module, NoLogPasswordDetector.check(task(module, mapOf("name" to "app", "login_password" to "{{ root }}", "state" to "absent")), false))
            assertNotNull("$module, with the user's password", NoLogPasswordDetector.check(task(module, mapOf("login_password" to "x", "password" to "y")), false))
        }
    }

    @Test
    fun doesNotFlagWhenModuleNameIsNull() {
        val finding = NoLogPasswordDetector.check(task(null), noLogInherited = false)
        assertNull(finding)
    }
}
