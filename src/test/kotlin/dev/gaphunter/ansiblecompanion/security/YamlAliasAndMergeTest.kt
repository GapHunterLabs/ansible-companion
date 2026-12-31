package dev.gaphunter.ansiblecompanion.security

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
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

    private fun task(yaml: String): YAMLSequenceItem {
        val file = myFixture.configureByText("main.yml", yaml.trimIndent() + "\n")
        return PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).first { item ->
            item.keysValues.any { it.keyText == "name" && (it.value as? YAMLScalar)?.textValue == "t" }
        }
    }

    private fun kinds(yaml: String): List<String> =
        AnsibleSecurityAnnotator().computeFindings(task(yaml))?.second.orEmpty().map { it.kind }

    // ---------- a long file ----------

    fun `test a file with an alias in each of a thousand tasks is read in a moment`() {
        val yaml = buildString {
            append("- name: first\n  ansible.builtin.file:\n    path: /a\n    state: touch\n    mode: &mode \"0644\"\n")
            repeat(1_000) { append("- name: t$it\n  ansible.builtin.file:\n    path: /a$it\n    state: touch\n    mode: *mode\n") }
        }
        val file = myFixture.configureByText("main.yml", yaml)
        val items = PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).toList()
        assertEquals("precondition", 1_001, items.size)
        val annotator = AnsibleSecurityAnnotator()
        val start = System.nanoTime()
        val found = items.flatMap { annotator.computeFindings(it)?.second.orEmpty() }
        val elapsed = (System.nanoTime() - start) / 1_000_000
        assertEquals("every alias is read", emptyList<String>(), found.map { it.kind })
        // Reading the anchors again for each task took over ten seconds here; once per file takes a tenth of one.
        assertTrue("$elapsed ms", elapsed < 4_000)
    }

    fun `test an anchor changed in the editor is read again`() {
        fun yaml(mode: String) = "- name: first\n  ansible.builtin.file:\n    path: /a\n    state: touch\n    mode: &mode $mode\n" +
            "- name: t\n  ansible.builtin.file:\n    path: /b\n    state: touch\n    mode: *mode\n"
        val file = myFixture.configureByText("main.yml", yaml("\"0644\""))
        val annotator = AnsibleSecurityAnnotator()
        fun kindsNow() = PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java)
            .map { item -> annotator.computeFindings(item)?.second.orEmpty().map { it.kind } }
        assertEquals("precondition", listOf(emptyList<String>(), emptyList()), kindsNow())
        val document = myFixture.editor.document
        val at = document.text.indexOf("\"0644\"")
        WriteCommandAction.runWriteCommandAction(project) { document.replaceString(at, at + "\"0644\"".length, "644") }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        assertEquals("the alias has the new value", listOf(listOf("RISKY_OCTAL"), listOf("RISKY_OCTAL")), kindsNow())
        val anchor = document.text.indexOf("&mode ")
        WriteCommandAction.runWriteCommandAction(project) { document.deleteString(anchor, anchor + "&mode ".length) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        assertEquals("an alias whose anchor is gone can't be read, so nothing is said about it", listOf(listOf("RISKY_OCTAL"), emptyList()), kindsNow())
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

    // ---------- values, blocks and fixes ----------

    fun `test an alias in an argument's value is read`() {
        val play = { value: String -> """
            - name: first
              ansible.builtin.debug:
                msg: hi
              vars:
                perms: &perms "0644"
                off: &off false
            - name: t
              ansible.builtin.get_url:
                url: https://example.com/a.tgz
                dest: /tmp/a.tgz
                $value
        """ }
        assertEquals("a mode through an alias", listOf("VALIDATE_CERTS_DISABLED"), kinds(play("mode: *perms\n                validate_certs: *off")))
        assertEquals("a mode alias with no anchor", emptyList<String>(), kinds(play("mode: *nowhere")))
    }

    fun `test an alias in place of args is read`() {
        assertEquals(emptyList<String>(), kinds("""
            - name: first
              ansible.builtin.copy: &shared
                src: a
                dest: /etc/a
                mode: "0644"
            - name: t
              ansible.builtin.copy:
              args: *shared
        """))
    }

    fun `test an alias in place of loop_control is read`() {
        assertEquals(listOf("NO_LOG_PASSWORD"), kinds("""
            - name: first
              ansible.builtin.debug:
                msg: hi
              vars:
                ctl: &ctl
                  loop_var: server
            - name: t
              community.mysql.mysql_user:
                name: app
                login_password: "{{ server.pw }}"
              loop: "{{ servers }}"
              loop_control: *ctl
        """))
    }

    fun `test a vault include that merges in an alias with no anchor says nothing about no_log`() {
        assertEquals(emptyList<String>(), kinds("""
            - <<: *missing
              name: t
              ansible.builtin.include_vars: secrets/vault.yml
        """))
        assertEquals("the same task without the merge", listOf("NO_LOG_VAULT_INCLUDE"), kinds("""
            - name: t
              ansible.builtin.include_vars: secrets/vault.yml
        """))
    }

    fun `test a block's no_log can come through a merge`() {
        fun play(common: String) = """
            - name: common
              ansible.builtin.debug:
                msg: hi
              vars:
                shared: &quiet
                  $common
            - <<: *quiet
              block:
                - name: t
                  ansible.builtin.user:
                    name: deploy
                    password: "{{ deploy_hash }}"
        """
        assertEquals("no_log merged into the block", emptyList<String>(), kinds(play("no_log: true")))
        assertEquals("the block merges something else", listOf("NO_LOG_PASSWORD"), kinds(play("become: true")))
        assertEquals("a block merge that can't be read", emptyList<String>(), kinds(play("become: true").replace("<<: *quiet", "<<: *nowhere")))
    }

    fun `test a merge that can't be read hides the later sources, not the earlier ones`() {
        fun play(sources: String) = """
            - name: first
              ansible.builtin.get_url: &loose
                validate_certs: false
                mode: "0644"
                url: https://example.com/a.tgz
                dest: /tmp/a.tgz
            - name: t
              ansible.builtin.get_url:
                <<: [$sources]
                url: https://example.com/b.tgz
        """
        assertEquals("the unread one comes first", emptyList<String>(), kinds(play("*nowhere, *loose")))
        assertEquals("the unread one comes after", listOf("VALIDATE_CERTS_DISABLED"), kinds(play("*loose, *nowhere")))
    }

    fun `test two merge keys in one mapping are not guessed at`() {
        assertEquals(emptyList<String>(), kinds("""
            - name: first
              ansible.builtin.copy: &a
                src: a
              vars:
                b: &b
                  dest: /etc/b
            - name: t
              ansible.builtin.copy:
                <<: *a
                <<: *b
        """))
    }

    fun `test a fix is never offered on an alias, so the anchor it shares is never edited`() {
        val item = task("""
            - name: first
              ansible.builtin.get_url: &download
                validate_certs: false
                mode: "0644"
                url: https://example.com/a.tgz
                dest: /tmp/a.tgz
            - name: t
              ansible.builtin.get_url: *download
        """)
        assertEquals(listOf("VALIDATE_CERTS_DISABLED"), AnsibleSecurityAnnotator().computeFindings(item)?.second?.map { it.kind })
        assertEquals(emptyList<Any>(), dev.gaphunter.ansiblecompanion.fixes.SafetyFixPlanner.fixesFor(item, "VALIDATE_CERTS_DISABLED"))
    }

    fun `test a merge that repeats itself many times over is read once per mapping`() {
        // Each level merges the one below it twice: read naively, 2^13 mappings, far over the step budget.
        val anchors = (1..12).joinToString("") { "\n    l$it: &l$it\n      <<: [*l${it - 1}, *l${it - 1}]" }
        val yaml = "- name: first\n  ansible.builtin.debug:\n    msg: hi\n  vars:\n    l0: &l0\n      src: a$anchors\n" +
            "- name: t\n  ansible.builtin.copy:\n    <<: *l12\n    dest: /etc/a\n"
        assertEquals(listOf("RISKY_FILE_PERMISSIONS"), kinds(yaml))
    }

    fun `test merges nested deeper than any real playbook say nothing`() {
        fun chain(levels: Int): String {
            val anchors = (1..levels).joinToString("") { "\n    l$it: &l$it\n      <<: *l${it - 1}" }
            return "- name: first\n  ansible.builtin.debug:\n    msg: hi\n  vars:\n    l0: &l0\n      src: a$anchors\n" +
                "- name: t\n  ansible.builtin.copy:\n    <<: *l$levels\n    dest: /etc/a\n"
        }
        assertEquals("50 levels", listOf("RISKY_FILE_PERMISSIONS"), kinds(chain(50)))
        assertEquals("80 levels", emptyList<String>(), kinds(chain(80)))
    }

    fun `test a merge list longer than the step budget says nothing`() {
        fun wide(sources: Int): String {
            val anchors = (0 until sources).joinToString("") { "\n    a$it: &a$it\n      k$it: v" }
            val list = (0 until sources).joinToString(", ") { "*a$it" }
            return "- name: first\n  ansible.builtin.debug:\n    msg: hi\n  vars:$anchors\n" +
                "- name: t\n  ansible.builtin.copy:\n    <<: [$list]\n    dest: /etc/a\n"
        }
        assertEquals("900 sources", listOf("RISKY_FILE_PERMISSIONS"), kinds(wide(900)))
        assertEquals("1100 sources", emptyList<String>(), kinds(wide(1100)))
    }
}
