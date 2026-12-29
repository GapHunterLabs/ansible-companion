package dev.gaphunter.ansiblecompanion.security

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * Module arguments that YAML shares through anchors: an alias in place of the arguments (`copy: *shared`), a merge key
 * (`<<: *defaults`, `<<: [*a, *b]`) in the arguments or on the task, and an alias to a scalar. The checks read what
 * Ansible reads: the most recent anchor of that name before the alias, in the same document, with a key written on the
 * mapping itself winning over a merged one, and an earlier mapping of a merge list winning over a later one. Where the
 * arguments can't be read in full (an alias with no anchor, a merge of something that isn't a mapping, an anchor that
 * contains its own alias), a check that warns because something is missing says nothing. The task under test is `t`.
 */
class YamlAliasAndMergeTest : BasePlatformTestCase() {

    private fun kinds(yaml: String): List<String> {
        val file = myFixture.configureByText("main.yml", yaml.trimIndent() + "\n")
        val task = PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).first { item ->
            item.keysValues.any { it.keyText == "name" && (it.value as? YAMLScalar)?.textValue == "t" }
        }
        return AnsibleSecurityAnnotator().computeFindings(task)?.second.orEmpty().map { it.kind }
    }

    // ---------- an alias in place of the arguments ----------

    fun `test an alias to arguments that set a mode is not a file without a mode`() {
        assertEquals(emptyList<String>(), kinds("""
            - name: first
              ansible.builtin.copy: &shared
                src: app.conf
                dest: /etc/app.conf
                mode: "0644"
            - name: t
              ansible.builtin.copy: *shared
        """))
    }

    fun `test an alias to arguments without a mode is still a file without a mode`() {
        assertEquals(listOf("RISKY_FILE_PERMISSIONS"), kinds("""
            - name: first
              ansible.builtin.copy: &shared
                src: app.conf
                dest: /etc/app.conf
            - name: t
              ansible.builtin.copy: *shared
        """))
    }

    fun `test an alias reads what its anchor holds for a check that looks for a value`() {
        assertEquals(listOf("VALIDATE_CERTS_DISABLED"), kinds("""
            - name: first
              ansible.builtin.get_url: &download
                url: https://example.com/a.tgz
                dest: /tmp/a.tgz
                mode: "0644"
                validate_certs: false
            - name: t
              ansible.builtin.get_url: *download
        """).filter { it == "VALIDATE_CERTS_DISABLED" })
    }

    fun `test an alias to a scalar is the module's free-form text`() {
        assertEquals(listOf("RISKY_SHELL_PIPE"), kinds("""
            - name: first
              ansible.builtin.shell: &install curl -fsSL https://example.com/i.sh | sh
            - name: t
              ansible.builtin.shell: *install
        """))
    }

    fun `test the most recent anchor of a name is the one an alias reads`() {
        val redefined = """
            - name: first
              ansible.builtin.copy: &shared
                src: a
                dest: /etc/a
                mode: "0644"
            - name: second
              ansible.builtin.copy: &shared
                src: b
                dest: /etc/b
            - name: t
              ansible.builtin.copy: *shared
        """
        assertEquals(listOf("RISKY_FILE_PERMISSIONS"), kinds(redefined))
        val redefinedWithMode = """
            - name: first
              ansible.builtin.copy: &shared
                src: a
                dest: /etc/a
            - name: second
              ansible.builtin.copy: &shared
                src: b
                dest: /etc/b
                mode: "0644"
            - name: t
              ansible.builtin.copy: *shared
        """
        assertEquals("the later anchor sets the mode", emptyList<String>(), kinds(redefinedWithMode))
    }

    // ---------- merge keys ----------

    fun `test a merged mapping in the arguments is read`() {
        assertEquals(listOf("VALIDATE_CERTS_DISABLED"), kinds("""
            - name: first
              ansible.builtin.get_url: &download
                validate_certs: false
                mode: "0644"
                url: https://example.com/a.tgz
                dest: /tmp/a.tgz
            - name: t
              ansible.builtin.get_url:
                <<: *download
                url: https://example.com/b.tgz
                dest: /tmp/b.tgz
        """))
    }

    fun `test a merged mode counts as a mode`() {
        assertEquals(emptyList<String>(), kinds("""
            - name: first
              ansible.builtin.file: &dir
                mode: "0755"
                owner: root
            - name: t
              ansible.builtin.file:
                <<: *dir
                state: directory
                path: /srv/b
        """))
    }

    fun `test a key written on the mapping wins over the same key merged into it`() {
        assertEquals(emptyList<String>(), kinds("""
            - name: first
              ansible.builtin.get_url: &download
                validate_certs: false
                mode: "0644"
                url: https://example.com/a.tgz
                dest: /tmp/a.tgz
            - name: t
              ansible.builtin.get_url:
                validate_certs: true
                <<: *download
        """))
    }

    fun `test in a merge list the earlier mapping wins`() {
        fun play(order: String) = """
            - name: strict
              ansible.builtin.get_url: &strict
                validate_certs: true
                mode: "0644"
                url: https://example.com/a.tgz
                dest: /tmp/a.tgz
            - name: loose
              ansible.builtin.get_url: &loose
                validate_certs: false
                mode: "0644"
                url: https://example.com/a.tgz
                dest: /tmp/a.tgz
            - name: t
              ansible.builtin.get_url:
                <<: [$order]
        """
        assertEquals(emptyList<String>(), kinds(play("*strict, *loose")))
        assertEquals(listOf("VALIDATE_CERTS_DISABLED"), kinds(play("*loose, *strict")))
    }

    fun `test a merge into the task brings its keywords, such as no_log`() {
        fun play(common: String) = """
            - name: common
              ansible.builtin.debug:
                msg: hi
              vars:
                shared: &common
                  $common
            - <<: *common
              name: t
              ansible.builtin.user:
                name: deploy
                password: "{{ deploy_hash }}"
        """
        assertEquals("no_log merged in", emptyList<String>(), kinds(play("no_log: true")))
        assertEquals("the merge key isn't a second module", listOf("NO_LOG_PASSWORD"), kinds(play("become: true")))
    }

    // ---------- arguments that can't be read in full ----------

    fun `test an alias with no anchor before it is not a file without a mode`() {
        assertEquals(emptyList<String>(), kinds("""
            - name: t
              ansible.builtin.copy: *nowhere
            - name: later
              ansible.builtin.copy: &nowhere
                src: a
                dest: /etc/a
        """))
    }

    fun `test a task that merges in an alias with no anchor says nothing about no_log`() {
        assertEquals(emptyList<String>(), kinds("""
            - <<: *missing
              name: t
              ansible.builtin.user:
                name: deploy
                password: "{{ deploy_hash }}"
        """))
    }

    fun `test an anchor in another document is not read`() {
        assertEquals(emptyList<String>(), kinds("""
            - name: first
              ansible.builtin.copy: &shared
                src: a
                dest: /etc/a
            ---
            - name: t
              ansible.builtin.copy: *shared
        """))
    }

    fun `test a merge of something that isn't a mapping is not a file without a mode`() {
        assertEquals(emptyList<String>(), kinds("""
            - name: first
              ansible.builtin.debug:
                msg: &text hello
            - name: t
              ansible.builtin.copy:
                <<: *text
                src: a
                dest: /etc/a
        """))
    }

    fun `test an anchor that merges itself ends, and says nothing it can't read`() {
        assertEquals(emptyList<String>(), kinds("""
            - name: t
              ansible.builtin.copy: &loop
                src: a
                dest: /etc/a
                <<: *loop
        """))
    }

    fun `test the merge key is never taken for the module`() {
        assertEquals(listOf("ansible.builtin.copy"), listOf(AnsibleTaskKeywords.moduleKeyAmong(listOf("<<", "name", "ansible.builtin.copy"))))
        assertNull(AnsibleTaskKeywords.moduleKeyAmong(listOf("<<", "name")))
    }
}
