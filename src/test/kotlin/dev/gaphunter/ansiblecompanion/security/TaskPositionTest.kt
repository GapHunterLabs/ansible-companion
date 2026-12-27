package dev.gaphunter.ansiblecompanion.security

import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * Which list items the safety checks read as tasks, decided by the YAML alone. The item under test is named `t`.
 */
class TaskPositionTest : BasePlatformTestCase() {

    private fun positioned(yaml: String): Boolean {
        val file = myFixture.configureByText("any.yml", yaml.trimIndent() + "\n")
        val item = PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).first { candidate ->
            candidate.keysValues.any { it.keyText == "name" && (it.value as? YAMLScalar)?.textValue == "t" }
        }
        return AnsibleSecurityAnnotator().isTaskPositioned(item)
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
