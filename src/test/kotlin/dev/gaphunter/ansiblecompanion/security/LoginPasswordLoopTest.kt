package dev.gaphunter.ansiblecompanion.security

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * A database module hides its `login_password` in its own output (`no_log=True` in the argument spec of every
 * ansible.mysql and community.postgresql module). A loop item is not hidden: Ansible prints it for each iteration
 * unless the task sets `no_log`, in full with `-v` even when `loop_control.label` is set. So `login_password` is
 * flagged only when its value comes from the loop item. Real YAML, through the extractor the editor uses; the task
 * under test is named `t`.
 */
class LoginPasswordLoopTest : BasePlatformTestCase() {

    private fun finding(yaml: String): SecurityFinding? {
        val file = myFixture.configureByText("main.yml", yaml.trimIndent() + "\n")
        val task = PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).first { item ->
            item.keysValues.any { it.keyText == "name" && (it.value as? YAMLScalar)?.textValue == "t" }
        }
        return NoLogPasswordDetector.check(AnsibleTaskExtractor.extract(task), AnsibleTaskExtractor.resolveNoLogInherited(task))
    }

    // ---------- flagged: the password comes from the loop item ----------

    fun `test login_password from the loop item is flagged`() {
        val f = finding("""
            - name: t
              community.mysql.mysql_db:
                name: "{{ item.db }}"
                login_user: admin
                login_password: "{{ item.admin_password }}"
              loop: "{{ instances }}"
        """)
        assertNotNull(f)
        assertEquals("NO_LOG_PASSWORD", f!!.kind)
        assertFalse("the message never repeats the value", "item.admin_password" in f.message)
    }

    fun `test every with_ lookup counts as a loop`() {
        for (lookup in listOf("with_items", "with_dict", "with_list")) {
            assertNotNull(lookup, finding("""
                - name: t
                  community.postgresql.postgresql_query:
                    query: SELECT 1
                    login_password: "{{ item.value.password }}"
                  $lookup: "{{ servers }}"
            """))
        }
    }

    fun `test a renamed loop variable is followed`() {
        assertNotNull(finding("""
            - name: t
              ansible.mysql.mysql_query:
                query: SELECT 1
                login_password: "{{ server.password }}"
              loop: "{{ servers }}"
              loop_control:
                loop_var: server
        """))
    }

    fun `test a label does not hide the item from verbose output`() {
        assertNotNull(finding("""
            - name: t
              community.mysql.mysql_db:
                name: app
                login_password: "{{ item.password }}"
              loop: "{{ servers }}"
              loop_control:
                label: "{{ item.host }}"
        """))
    }

    fun `test the key value style and args are read too`() {
        assertNotNull("key=value, quoted", finding("""
            - name: t
              community.postgresql.postgresql_query: "query='SELECT 1' login_password='{{ item.pw }}'"
              loop: "{{ servers }}"
        """))
        assertNotNull("key=value, Jinja with spaces", finding("""
            - name: t
              community.postgresql.postgresql_query: query=x login_password={{ item.pw }} db=app
              loop: "{{ servers }}"
        """))
        assertNotNull("args", finding("""
            - name: t
              community.mysql.mysql_db:
                name: app
              args:
                login_password: "{{ item.pw }}"
              loop: "{{ servers }}"
        """))
    }

    fun `test the moved mysql collection is known for the user password`() {
        assertNotNull(finding("""
            - name: t
              ansible.mysql.mysql_user:
                name: app
                password: "{{ app_password }}"
        """))
    }

    // ---------- not flagged ----------

    fun `test login_password from a fixed variable is not flagged, even in a loop`() {
        assertNull(finding("""
            - name: t
              community.mysql.mysql_db:
                name: "{{ item }}"
                login_password: "{{ mysql_root_password }}"
              loop: [app, reports]
        """))
    }

    fun `test login_password from item is not flagged without a loop on the task`() {
        // A task inside a file that an include_tasks loop runs: the include's own line prints the item, not this task.
        assertNull(finding("""
            - name: t
              community.mysql.mysql_db:
                name: app
                login_password: "{{ item.password }}"
        """))
    }

    fun `test no_log on the task or on its block silences it`() {
        assertNull("task", finding("""
            - name: t
              community.mysql.mysql_db:
                name: app
                login_password: "{{ item.password }}"
              loop: "{{ servers }}"
              no_log: true
        """))
        assertNull("block", finding("""
            - block:
                - name: t
                  community.mysql.mysql_db:
                    name: app
                    login_password: "{{ item.password }}"
                  loop: "{{ servers }}"
              no_log: true
        """))
    }

    private fun loopedLogin(value: String) = finding("""
        - name: t
          community.mysql.mysql_db:
            name: app
            login_password: "$value"
          loop: "{{ servers }}"
    """)

    fun `test the item itself or a path into it carries the password`() {
        for (value in listOf(
            "{{ item }}", "{{item.pw}}", "{{ item['admin_password'] }}", "{{ item.value.password }}",
            "{{ item.pw | default(omit) }}", "{{ item.pw|b64decode }}", "x{{ item.pw }}",
        )) {
            assertNotNull(value, loopedLogin(value))
        }
    }

    fun `test the item used as a key or an argument does not carry the password`() {
        for (value in listOf(
            "{{ passwords[item] }}", "{{ vault_passwords[item.name] }}", "{{ lookup('vars', item ~ '_password') }}",
            "{{ item.name ~ '_pw' }}", "{{ 'x' if item.admin else 'y' }}",
        )) {
            assertNull(value, loopedLogin(value))
        }
    }

    fun `test names that only contain the loop variable are not a use of it`() {
        for (value in listOf("{{ items_password }}", "{{ my_item }}", "{{ vault.item }}", "item", "{{ itemized }}", "{{ item_pw }}")) {
            assertNull(value, loopedLogin(value))
        }
    }

    fun `test a loop_var that is not a plain name is not guessed`() {
        assertNull(finding("""
            - name: t
              community.mysql.mysql_db:
                name: app
                login_password: "{{ item.password }}"
              loop: "{{ servers }}"
              loop_control:
                loop_var: "{{ name_of_var }}"
        """))
    }

    fun `test the default loop variable is not used once loop_var renames it`() {
        assertNull(finding("""
            - name: t
              community.mysql.mysql_db:
                name: app
                login_password: "{{ item.password }}"
              loop: "{{ servers }}"
              loop_control:
                loop_var: server
        """))
    }
}
