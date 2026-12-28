package dev.gaphunter.ansiblecompanion.security

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * Which list items the safety checks read as tasks, decided by the YAML alone. The item under test is the one whose
 * own mapping has `name: t`. Not `keysValues`, which reads the first mapping anywhere below an item, so it would also
 * match the outer item of `- - name: t`.
 */
class TaskPositionTest : BasePlatformTestCase() {

    private fun items(yaml: String): List<YAMLSequenceItem> {
        val file = myFixture.configureByText("any.yml", yaml.trimIndent() + "\n")
        return PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).toList()
    }

    private fun positioned(yaml: String): Boolean {
        val item = items(yaml).single { candidate ->
            ((candidate.value as? YAMLMapping)?.getKeyValueByKey("name")?.value as? YAMLScalar)?.textValue == "t"
        }
        return AnsibleSecurityAnnotator().isTaskPositioned(item)
    }

    fun `test an item whose value is a list or a scalar is not a task`() {
        val nested = items("- - name: t\n    ansible.builtin.ping:\n")
        assertEquals("the outer item and the inner one", 2, nested.size)
        assertFalse("the outer item, whose value is a list", AnsibleSecurityAnnotator().isTaskPositioned(nested[0]))
        assertFalse("a scalar item", AnsibleSecurityAnnotator().isTaskPositioned(items("- ansible.builtin.ping\n").single()))
        assertFalse("an empty item", AnsibleSecurityAnnotator().isTaskPositioned(items("-\n- name: x\n").first()))
    }

    fun `test a top-level task is a task`() {
        assertTrue(positioned("- name: t\n  ansible.builtin.ping:\n"))
    }

    fun `test a top-level play is not a task`() {
        assertFalse(positioned("- name: t\n  hosts: web\n  tasks: []\n"))
        assertFalse("a play with no other key", positioned("- name: t\n  hosts: all\n"))
    }

    fun `test an entry that imports a playbook is not a task`() {
        for (key in listOf("import_playbook", "ansible.builtin.import_playbook", "ansible.legacy.import_playbook")) {
            assertFalse(key, positioned("- name: t\n  $key: web.yml\n"))
        }
    }

    fun `test a key named hosts deeper in the task does not make it a play`() {
        assertTrue(positioned("- name: t\n  community.general.ini_file:\n    path: /etc/x\n    section: hosts\n    option: hosts\n"))
    }

    fun `test every task-list key holds tasks`() {
        for (key in listOf("tasks", "handlers", "pre_tasks", "post_tasks", "block", "rescue", "always")) {
            assertTrue(key, positioned("- hosts: all\n  $key:\n    - name: t\n      ansible.builtin.ping:\n"))
        }
    }

    fun `test other lists do not hold tasks`() {
        assertFalse("roles", positioned("- hosts: all\n  roles:\n    - name: t\n      role: web\n"))
        assertFalse("loop", positioned("- name: x\n  ansible.builtin.debug:\n  loop:\n    - name: t\n"))
        assertFalse("a list inside a list", positioned("- - name: t\n    ansible.builtin.ping:\n"))
        assertFalse("a list under a top-level key", positioned("jobs:\n  - name: t\n    run: x\n"))
    }

    fun `test each document of a file is decided on its own`() {
        assertTrue(positioned("- hosts: all\n---\n- name: t\n  ansible.builtin.ping:\n"))
    }
}
