package dev.gaphunter.ansiblecompanion.detection

import com.intellij.psi.util.PsiTreeUtil
import dev.gaphunter.ansiblecompanion.fixes.SafetyFixTestBase
import dev.gaphunter.ansiblecompanion.migration.AnsibleLegacyFactVariableInspection
import dev.gaphunter.ansiblecompanion.navigation.AnsibleRoleGotoDeclarationHandler
import dev.gaphunter.ansiblecompanion.security.AnsibleTaskExtractor
import dev.gaphunter.ansiblecompanion.vault.VaultEditorOps
import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * A value may have an anchor and a tag before it (`&name`, `!!str`). The IDE's own reading of `&name "text"` is
 * `name "text`: the checks would miss a finding or make one up, and Vault would encrypt that instead of the secret.
 */
class YamlScalarTextTest : SafetyFixTestBase() {
    private var opened = 0

    private fun open(yaml: String) = open("scalar${opened++}.yml", yaml)

    private fun scalar(value: String): YAMLScalar {
        open("- name: a\n  key: $value\n")
        val written = PsiTreeUtil.findChildrenOfType(myFixture.file, YAMLKeyValue::class.java).single { it.keyText == "key" }.value
        return YamlScalarText.unwrap(written) as YAMLScalar
    }

    fun `test the value and its start don't count the anchor nor the tag`() {
        val written = mapOf(
            "text" to "text", "\"text\"" to "text", "'text'" to "text",
            "&a text" to "text", "&a \"text\"" to "text", "&a 'text'" to "text",
            "&a !!str \"text\"" to "text", "!!str &a \"text\"" to "text", "!!str 'text'" to "text", "!!str &a text" to "text",
            "&a \"\"" to "", "&a ''" to "", "&a \"a \\\"b\\\"\"" to "a \"b\"", "&a 'it''s'" to "it's", "&a 'C:\\new'" to "C:\\new", "&a \"C:\\\\new\\n\"" to "C:\\new\n",
            "&a \"one\n    two\"" to "one two", "&a 'one\n\n    two'" to "one\ntwo", "&a 'a: b # c'" to "a: b # c", "&a \"\\\"\"" to "\"",
            // Nothing before the quote: what looks like an anchor is the text.
            "\"&a \\\"text\"" to "&a \"text", "'a \"text'" to "a \"text",
            // On the line below its anchor or its tag.
            "&a\n    text" to "text", "&a\n    \"text\"" to "text", "!!str\n    'text'" to "text",
        )
        for ((yaml, value) in written) {
            val scalar = scalar(yaml)
            assertEquals(yaml, value, YamlScalarText.valueOf(scalar))
            val start = yaml.removePrefix("!!str").trimStart().removePrefix("&a ").removePrefix("&a\n").trimStart().removePrefix("!!str ")
            assertEquals("$yaml: where it starts", start, myFixture.file.text.substring(YamlScalarText.startOffset(scalar)).removeSuffix("\n"))
        }
    }

    fun `test a mapping, a sequence and nothing at all are left as they are`() {
        open("- name: a\n  one: &m\n    b: c\n  two: &s\n    - b\n  three:\n")
        val values = PsiTreeUtil.findChildrenOfType(myFixture.file, YAMLKeyValue::class.java).filter { it.keyText in setOf("one", "two", "three") }.map { it.value }
        assertEquals(3, values.size)
        for (value in values) assertSame(value, YamlScalarText.unwrap(value))
        assertNull(YamlScalarText.unwrap(null))
    }

    // ---------- the checks ----------

    private fun parameters(yaml: String): Map<String, String> {
        open(yaml)
        return AnsibleTaskExtractor.extract(PsiTreeUtil.findChildrenOfType(myFixture.file, YAMLSequenceItem::class.java).first()).parameters
    }

    fun `test an argument in quotes with an anchor is read as its text`() {
        val read = parameters("- name: a\n  ansible.builtin.apt:\n    name: &n \"git\"\n    state: &s 'latest'\n    pkg: &p\n      curl\n")
        assertEquals(mapOf("name" to "git", "state" to "latest", "pkg" to "curl"), read)
        assertEquals(listOf("PACKAGE_LATEST"), findingKinds())
    }

    fun `test no_log in quotes with an anchor, or on the line below it, hides the password`() {
        for (value in listOf("&hide \"true\"", "&hide 'yes'", "&hide !!bool \"true\"", "&hide\n    true")) {
            open("- name: a\n  no_log: $value\n  ansible.builtin.user:\n    name: a\n    password: \"{{ pw }}\"\n")
            assertEquals(value, emptyList<String>(), findingKinds())
        }
        for (value in listOf("&hide \"false\"", "&hide\n    false")) {
            open("- name: a\n  no_log: $value\n  ansible.builtin.user:\n    name: a\n    password: \"{{ pw }}\"\n")
            assertEquals(value, listOf("NO_LOG_PASSWORD"), findingKinds())
        }
    }

    fun `test a module whose mapping has an anchor still gets its fix`() {
        open("- name: a\n  ansible.builtin.apt: &apt\n    name: git\n    state: latest\n")
        caretOn("ansible.builtin.apt")
        launch("Use state: present")
        assertEquals("- name: a\n  ansible.builtin.apt: &apt\n    name: git\n    state: present\n", text)
    }

    // ---------- the migration check ----------

    fun `test a condition in quotes with an anchor is checked, and its name isn't taken for a variable`() {
        val condition = scalar("text").let {
            open("- name: a\n  when: &ansible_distribution \"ansible_os_family == 'Debian'\"\n  ansible.builtin.debug:\n    msg: hi\n")
            PsiTreeUtil.findChildrenOfType(myFixture.file, YAMLKeyValue::class.java).single { it.keyText == "when" }.value as YAMLScalar
        }
        val hits = AnsibleLegacyFactVariableInspection.hitsIn(condition)
        assertEquals(listOf("ansible_os_family"), hits.map { it.variable })
        assertEquals("ansible_os_family", condition.text.substring(hits[0].start, hits[0].end))
    }

    // ---------- the role navigation ----------

    fun `test a role in quotes with an anchor opens its tasks`() {
        val target = myFixture.addFileToProject("roles/nginx/tasks/main.yml", "- name: a\n  ansible.builtin.debug:\n    msg: hi\n")
        for (role in listOf("&web \"nginx\"", "&web 'nginx'", "&web nginx")) {
            val site = myFixture.configureByText("site.yml", "- hosts: all\n  roles:\n    - role: $role\n")
            val at = site.findElementAt(site.text.indexOf("nginx"))!!
            val targets = AnsibleRoleGotoDeclarationHandler(isLicensed = { true }).getGotoDeclarationTargets(at, at.textOffset, myFixture.editor)
            assertEquals(role, listOf(target), targets.orEmpty().toList())
        }
    }

    // ---------- Vault ----------

    fun `test Vault encrypts the text in the quotes, not the anchor before it`() {
        for ((value, secret) in listOf("&p <selection>\"s3cret\"</selection>" to "s3cret", "&p '<selection>it''s</selection>'" to "it's", "&p <selection>'C:\\new'</selection>" to "C:\\new", "!!str &p \"<selection>a b</selection>\"" to "a b")) {
            myFixture.configureByText("vars.yml", "pass: $value\nother: *p\n")
            VaultEditorOps.encryptSelection(project, myFixture.editor, "pw")
            assertTrue(text, text.startsWith("pass: !vault &p |\n  \$ANSIBLE_VAULT;1.1;AES256\n"))
            val block = text.indexOf("!vault")
            myFixture.editor.selectionModel.setSelection(block, text.indexOf("\nother"))
            VaultEditorOps.decryptSelection(project, myFixture.editor, "pw")
            assertEquals(value, "pass: &p '${secret.replace("'", "''")}'\nother: *p\n", text)
        }
    }
}
