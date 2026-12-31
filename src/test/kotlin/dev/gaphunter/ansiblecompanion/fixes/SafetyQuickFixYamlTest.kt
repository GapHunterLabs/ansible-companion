package dev.gaphunter.ansiblecompanion.fixes

import com.intellij.psi.util.PsiTreeUtil
import dev.gaphunter.ansiblecompanion.security.AnsibleSecurityAnnotator
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * What a fix leaves of the YAML around the value it changes: the anchor another task's alias needs, the trailing blank
 * lines a `|+` block keeps, and, where a key is written twice, the one Ansible reads. Also the updates of every
 * package, which `state: present` would turn into something else, so they get no fix.
 */
class SafetyQuickFixYamlTest : SafetyFixTestBase() {
    private var opened = 0

    private fun open(yaml: String) = open("yaml${opened++}.yml", yaml)

    private fun fixed(yaml: String, caret: String, fix: String): String {
        open(yaml)
        caretOn(caret)
        launch(fix)
        assertNoSyntaxErrors(fix)
        return text
    }

    // ---------- the anchor of the value ----------

    fun `test the anchor of validate_certs stays for the task that uses its alias`() = assertEquals(
        "- name: a\n  ansible.builtin.uri:\n    url: https://example.com/a\n    validate_certs: &verify true\n" +
            "- name: b\n  ansible.builtin.uri:\n    url: https://example.com/b\n    validate_certs: *verify\n",
        fixed(
            "- name: a\n  ansible.builtin.uri:\n    url: https://example.com/a\n    validate_certs: &verify false\n" +
                "- name: b\n  ansible.builtin.uri:\n    url: https://example.com/b\n    validate_certs: *verify\n",
            "ansible.builtin.uri", "Set validate_certs: true",
        ),
    )

    fun `test the anchor of state stays`() = assertEquals(
        "- name: a\n  ansible.builtin.apt:\n    name: git\n    state: &pkg present\n",
        fixed("- name: a\n  ansible.builtin.apt:\n    name: git\n    state: &pkg latest\n", "ansible.builtin.apt", "Use state: present"),
    )

    fun `test the anchor of a mode stays`() = assertEquals(
        "- name: a\n  ansible.builtin.template:\n    src: a.j2\n    dest: /a\n    mode: &m \"0755\"\n",
        fixed(
            "- name: a\n  ansible.builtin.template:\n    src: a.j2\n    dest: /a\n    mode: &m 755\n",
            "ansible.builtin.template", "Quote the mode as \"0755\"",
        ),
    )

    fun `test the anchor of no_log stays`() = assertEquals(
        "- name: a\n  ansible.builtin.user:\n    name: a\n    password: \"{{ pw }}\"\n  no_log: &hide true\n",
        fixed(
            "- name: a\n  ansible.builtin.user:\n    name: a\n    password: \"{{ pw }}\"\n  no_log: &hide false\n",
            "ansible.builtin.user", "Set no_log: true",
        ),
    )

    fun `test the anchor of a quoted value stays, and the quotes go with the value`() = assertEquals(
        "- name: a\n  ansible.builtin.apt:\n    name: git\n    state: &pkg present  # newest\n",
        fixed("- name: a\n  ansible.builtin.apt:\n    name: git\n    state: &pkg \"latest\"  # newest\n", "ansible.builtin.apt", "Use state: present"),
    )

    fun `test an anchor and a tag, in either order, both stay`() {
        for (properties in listOf("&pkg !!str", "!!str &pkg", "!!str")) {
            assertEquals(
                properties,
                "- name: a\n  ansible.builtin.apt:\n    name: git\n    state: $properties present\n",
                fixed("- name: a\n  ansible.builtin.apt:\n    name: git\n    state: $properties latest\n", "ansible.builtin.apt", "Use state: present"),
            )
        }
    }

    fun `test an anchor on the line above its value stays there`() = assertEquals(
        "- name: a\n  ansible.builtin.apt:\n    name: git\n    state: &pkg\n      present\n",
        fixed("- name: a\n  ansible.builtin.apt:\n    name: git\n    state: &pkg\n      latest\n", "ansible.builtin.apt", "Use state: present"),
    )

    fun `test fix all keeps every anchor`() {
        val after = fixed(
            "- name: a\n  ansible.builtin.uri:\n    url: https://example.com/a\n    validate_certs: &verify false\n" +
                "- name: b\n  ansible.builtin.apt:\n    name: git\n    state: &pkg latest\n",
            "ansible.builtin.uri", FIX_ALL,
        )
        assertTrue(after, "validate_certs: &verify true\n" in after)
        assertTrue(after, "state: &pkg present\n" in after)
    }

    // ---------- a key written twice ----------

    private val user = "  ansible.builtin.user:\n    name: a\n    password: \"{{ pw }}\"\n"

    fun `test of two no_log keys the last one, which Ansible reads, is set`() = assertEquals(
        "- name: a\n  no_log: false\n$user  no_log: true\n",
        fixed("- name: a\n  no_log: false\n$user  no_log: false\n", "ansible.builtin.user", "Set no_log: true"),
    )

    fun `test a no_log true that a later false overrides is still a finding`() {
        open("- name: a\n  no_log: true\n$user  no_log: false\n")
        assertEquals(listOf("NO_LOG_PASSWORD"), findingKinds())
        caretOn("ansible.builtin.user")
        launch("Set no_log: true")
        assertEquals("- name: a\n  no_log: true\n$user  no_log: true\n", text)
        assertEquals(emptyList<String>(), findingKinds())
    }

    fun `test a no_log false that a later true overrides is no finding`() {
        open("- name: a\n  no_log: false\n$user  no_log: true\n")
        assertEquals(emptyList<String>(), findingKinds())
    }

    fun `test a last no_log that is a template gets no fix, whatever the first says`() {
        open("- name: a\n  no_log: false\n$user  no_log: \"{{ hide }}\"\n")
        assertEquals("precondition", listOf("NO_LOG_PASSWORD"), findingKinds())
        caretOn("ansible.builtin.user")
        assertEquals(emptyList<String>(), safetyFixes())
    }

    fun `test on a block too the last no_log is the one read`() {
        fun block(first: String, last: String) =
            "- name: outer\n  no_log: $first\n  block:\n    - name: a\n      ansible.builtin.user:\n        name: a\n        password: \"{{ pw }}\"\n  no_log: $last\n"
        open(block("true", "false"))
        assertEquals("Ansible reads false", listOf("NO_LOG_PASSWORD"), findingKinds())
        open(block("false", "true"))
        assertEquals("Ansible reads true", emptyList<String>(), findingKinds())
    }

    fun `test of two args the last one, which Ansible reads, is changed`() = assertEquals(
        "- name: a\n  ansible.builtin.apt:\n  args:\n    name: git\n    state: present\n  args:\n    name: git\n    state: present\n",
        fixed(
            "- name: a\n  ansible.builtin.apt:\n  args:\n    name: git\n    state: present\n  args:\n    name: git\n    state: latest\n",
            "ansible.builtin.apt", "Use state: present",
        ),
    )

    fun `test of one module written twice the last one, which Ansible reads, is checked and changed`() {
        open("- name: a\n  ansible.builtin.apt:\n    name: git\n    state: latest\n  ansible.builtin.apt:\n    name: git\n    state: present\n")
        assertEquals("Ansible reads the second, which is fine", emptyList<String>(), findingKinds())
        assertEquals(
            "- name: a\n  ansible.builtin.apt:\n    name: git\n    state: present\n  ansible.builtin.apt:\n    name: git\n    state: present\n",
            fixed(
                "- name: a\n  ansible.builtin.apt:\n    name: git\n    state: present\n  ansible.builtin.apt:\n    name: git\n    state: latest\n",
                "ansible.builtin.apt:\n    name: git\n    state: latest", "Use state: present",
            ),
        )
    }

    fun `test the warning is on the last of two module keys, whose arguments it is about`() {
        val yaml = "- name: a\n  ansible.builtin.apt:\n    name: git\n    state: present\n  ansible.builtin.apt:\n    name: git\n    state: latest\n"
        open(yaml)
        val item = PsiTreeUtil.findChildOfType(myFixture.file, YAMLSequenceItem::class.java)!!
        val (key, _) = AnsibleSecurityAnnotator().computeFindings(item)!!
        assertEquals(yaml.lastIndexOf("ansible.builtin.apt"), key.textRange.startOffset)
    }

    fun `test args aren't changed when a module line after an anchor sets the argument`() {
        val lines = listOf(
            "&line \"name=git state=latest\"", "&line \"state=latest name=git\"", "&line 'state=latest name=git'",
            "&line name=git state=latest",
        )
        for (line in lines) {
            open("- name: a\n  ansible.builtin.apt: $line\n  args:\n    state: latest\n")
            assertEquals("$line: precondition", listOf("PACKAGE_LATEST"), findingKinds())
            caretOn("ansible.builtin.apt")
            assertEquals("$line: Ansible reads the module line, not args", emptyList<String>(), safetyFixes())
        }
        assertEquals(
            "a line below its anchor can be changed, so the fix goes there",
            "- name: a\n  ansible.builtin.apt: &line\n    name=git state=present\n  args:\n    state: latest\n",
            fixed("- name: a\n  ansible.builtin.apt: &line\n    name=git state=latest\n  args:\n    state: latest\n", "ansible.builtin.apt", "Use state: present"),
        )
        assertEquals(
            "a module line that doesn't set it leaves it to args",
            "- name: a\n  ansible.builtin.apt: &line \"name=git\"\n  args:\n    state: present\n",
            fixed("- name: a\n  ansible.builtin.apt: &line \"name=git\"\n  args:\n    state: latest\n", "ansible.builtin.apt", "Use state: present"),
        )
    }

    // ---------- a block that keeps its trailing blank lines ----------

    private fun task(body: String, noLog: String = "") = "- name: a\n  ansible.builtin.uri:\n    url: https://example.com\n    password: x\n    body: $body$noLog"

    private val next = "- name: b\n  ansible.builtin.debug:\n    msg: hi\n"

    fun `test no_log goes after the blank lines a keep block holds`() {
        for (header in listOf("|+", ">+", "|2+", "|+2", "&text |+", "|+  # text")) {
            assertEquals(
                header,
                task("$header\n      line\n\n\n", "  no_log: true\n") + next,
                fixed(task("$header\n      line\n\n\n") + next, "ansible.builtin.uri", "Add no_log: true"),
            )
        }
    }

    fun `test no_log goes after a keep block's blank lines at the end of the file`() {
        assertEquals(
            task("|+\n      line\n\n", "  no_log: true\n"),
            fixed(task("|+\n      line\n\n"), "ansible.builtin.uri", "Add no_log: true"),
        )
        assertEquals(
            "with no blank line there is none to keep",
            task("|+\n      line\n", "  no_log: true\n"),
            fixed(task("|+\n      line\n"), "ansible.builtin.uri", "Add no_log: true"),
        )
    }

    fun `test after any other block no_log goes right after the last line with text`() {
        for (header in listOf("|", "|-", ">", ">-")) {
            assertEquals(
                header,
                task("$header\n      a + b\n", "  no_log: true\n") + "\n\n" + next,
                fixed(task("$header\n      a + b\n") + "\n\n" + next, "ansible.builtin.uri", "Add no_log: true"),
            )
        }
    }

    fun `test a block that ends the file without a line break gets no fix, which would add one to its text`() {
        for (header in listOf("|", "|+", ">")) {
            open(task("$header\n      line"))
            caretOn("ansible.builtin.uri")
            assertEquals(header, emptyList<String>(), safetyFixes())
        }
        assertEquals(
            "a block that drops its last line break loses nothing",
            task("|-\n      line\n", "  no_log: true"),
            fixed(task("|-\n      line"), "ansible.builtin.uri", "Add no_log: true"),
        )
    }

    fun `test a mode goes after a keep block's blank lines too`() = assertEquals(
        "- name: a\n  ansible.builtin.copy:\n    dest: /etc/motd\n    content: |+\n      hello\n\n    mode: \"0644\"\n$next",
        fixed(
            "- name: a\n  ansible.builtin.copy:\n    dest: /etc/motd\n    content: |+\n      hello\n\n$next",
            "ansible.builtin.copy", "Set mode: \"0644\" (everyone can read)",
        ),
    )

    // ---------- an update of every package ----------

    private fun assertNoLatestFix(why: String, yaml: String, caret: String) {
        open(yaml)
        assertEquals("$why: the warning stays", listOf("PACKAGE_LATEST"), findingKinds())
        caretOn(caret)
        assertEquals(why, emptyList<String>(), safetyFixes())
    }

    fun `test an update of every package gets no fix`() {
        for (module in listOf("ansible.builtin.dnf", "ansible.builtin.apt", "ansible.builtin.package", "yum", "community.general.zypper")) {
            assertNoLatestFix(module, "- name: a\n  $module:\n    name: \"*\"\n    state: latest\n", module)
        }
    }

    fun `test every way to write every package gets no fix`() {
        val dnf = "ansible.builtin.dnf"
        val ways = mapOf(
            "single quotes" to "    name: '*'\n    state: latest\n",
            "spaces" to "    name: \" * \"\n    state: latest\n",
            "pkg" to "    pkg: \"*\"\n    state: latest\n",
            "a list" to "    name:\n      - \"*\"\n    state: latest\n",
            "a flow list" to "    name: [\"*\"]\n    state: latest\n",
            "in a list with others" to "    name: [git, \"*\"]\n    state: latest\n",
            "with others and commas" to "    name: \"git, *\"\n    state: latest\n",
        )
        for ((why, arguments) in ways) assertNoLatestFix(why, "- name: a\n  $dnf:\n$arguments", dnf)
        assertNoLatestFix("key=value", "- name: a\n  yum: name=* state=latest\n", "yum")
        assertNoLatestFix("args", "- name: a\n  $dnf:\n  args:\n    name: \"*\"\n    state: latest\n", dnf)
        assertNoLatestFix(
            "an alias", "- name: z\n  ansible.builtin.debug:\n    msg: &every \"*\"\n- name: a\n  $dnf:\n    name: *every\n    state: latest\n", dnf,
        )
        assertNoLatestFix(
            "a merge", "- name: z\n  ansible.builtin.debug: &every\n    name: \"*\"\n- name: a\n  $dnf:\n    <<: *every\n    state: latest\n", dnf,
        )
    }

    fun `test every Chocolatey package is all, not a star`() {
        val choco = "- name: a\n  win_chocolatey:\n    name: %s\n    state: latest\n"
        for (name in listOf("all", "ALL", "[git, all]")) assertNoLatestFix(name, choco.format(name), "win_chocolatey")
        open(choco.format("allure"))
        caretOn("win_chocolatey")
        assertEquals(listOf(FIX_ALL, "Use state: present"), safetyFixes())
        open("- name: a\n  ansible.builtin.apt:\n    name: all\n    state: latest\n")
        caretOn("ansible.builtin.apt")
        assertEquals("for apt, all is a package name like any other", listOf(FIX_ALL, "Use state: present"), safetyFixes())
    }

    fun `test a name with a star in it still gets the fix`() {
        for (name in listOf("\"php*\"", "\"*-dev\"", "\"{{ package }}\"", "git")) {
            open("- name: a\n  ansible.builtin.dnf:\n    name: $name\n    state: latest\n")
            caretOn("ansible.builtin.dnf")
            assertEquals(name, listOf(FIX_ALL, "Use state: present"), safetyFixes())
        }
    }

    fun `test fix all leaves an update of every package as it is`() = assertEquals(
        "- name: a\n  ansible.builtin.dnf:\n    name: \"*\"\n    state: latest\n" +
            "- name: b\n  ansible.builtin.uri:\n    url: https://example.com\n    validate_certs: true\n",
        fixed(
            "- name: a\n  ansible.builtin.dnf:\n    name: \"*\"\n    state: latest\n" +
                "- name: b\n  ansible.builtin.uri:\n    url: https://example.com\n    validate_certs: false\n",
            "ansible.builtin.uri", FIX_ALL,
        ),
    )
}
