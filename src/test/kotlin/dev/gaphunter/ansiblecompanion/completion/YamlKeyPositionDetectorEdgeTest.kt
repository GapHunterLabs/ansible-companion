package dev.gaphunter.ansiblecompanion.completion

import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Task-key positions the original tests don't reach: handlers, pre_tasks, always, deep blocks and CRLF files. */
class YamlKeyPositionDetectorEdgeTest : BasePlatformTestCase() {

    /** Same approach as YamlKeyPositionDetectorTest: a real character at the caret, so the parser has a leaf there. */
    private fun isTopLevelAtCaret(text: String): Boolean {
        val offset = text.replace("\r\n", "\n").indexOf("<caret>")
        require(offset >= 0)
        myFixture.configureByText("playbook.yml", text.replace("<caret>", "X"))
        return YamlKeyPositionDetector.isCompletingTopLevelTaskKey(myFixture.file.findElementAt(offset)!!)
    }

    fun `test a new task under handlers, pre_tasks and post_tasks`() {
        for (section in listOf("handlers", "pre_tasks", "post_tasks", "tasks")) {
            assertTrue(section, isTopLevelAtCaret("- hosts: all\n  $section:\n    - name: a\n      ansible.builtin.debug:\n        msg: x\n    - <caret>"))
        }
    }

    fun `test a new task inside always`() {
        assertTrue(isTopLevelAtCaret("- name: b\n  block:\n    - name: a\n      ansible.builtin.debug:\n        msg: x\n  always:\n    - <caret>"))
    }

    fun `test three nested blocks`() {
        assertTrue(isTopLevelAtCaret("- block:\n    - block:\n        - block:\n            - <caret>"))
        assertFalse(isTopLevelAtCaret("- block:\n    - block:\n        - block:\n            - ansible.builtin.copy:\n                <caret>"))
    }

    fun `test a file with CRLF line endings`() {
        assertTrue(isTopLevelAtCaret("- name: a\r\n  ansible.builtin.debug:\r\n    msg: x\r\n- <caret>"))
        assertFalse(isTopLevelAtCaret("- ansible.builtin.copy:\r\n    <caret>"))
    }

    fun `test play-level keys are not task keys`() {
        assertFalse("a play's own key", isTopLevelAtCaret("- hosts: all\n  <caret>"))
        assertFalse("vars of a play", isTopLevelAtCaret("- hosts: all\n  vars:\n    <caret>"))
    }

    fun `test an empty file and a lone dash`() {
        assertTrue(isTopLevelAtCaret("- <caret>"))
        assertFalse(isTopLevelAtCaret("<caret>"))
    }

    fun `test a task key after delegate_to or local_action siblings`() {
        assertTrue(isTopLevelAtCaret("- name: a\n  delegate_to: localhost\n  <caret>"))
        assertTrue(isTopLevelAtCaret("- name: a\n  run_once: true\n  become: true\n  <caret>"))
    }

    fun `test several yaml documents in one file`() {
        assertTrue("first document", isTopLevelAtCaret("---\n- <caret>\n---\n- name: b\n  ansible.builtin.debug:\n    msg: x\n"))
        assertTrue("after a separator", isTopLevelAtCaret("---\n- name: a\n  ansible.builtin.debug:\n    msg: x\n---\n- <caret>"))
    }

    fun `test a key next to listen in a handler`() {
        assertTrue(isTopLevelAtCaret("- hosts: all\n  handlers:\n    - name: restart web\n      listen: web\n      <caret>"))
    }

    fun `test a play written name first, and an import_playbook entry`() {
        assertFalse(isTopLevelAtCaret("- name: web tier\n  hosts: web\n  <caret>"))
        assertFalse(isTopLevelAtCaret("- ansible.builtin.import_playbook: web.yml\n  <caret>"))
    }

    /** A task inside the play is still a task, and a task that merely mentions hosts in a value is one too. */
    fun `test tasks under a play and a hosts word in a value still complete`() {
        assertTrue(isTopLevelAtCaret("- hosts: all\n  tasks:\n    - <caret>"))
        assertTrue(isTopLevelAtCaret("- name: update hosts file\n  <caret>"))
    }
}
