package dev.gaphunter.ansiblecompanion.fixes

import com.intellij.psi.util.PsiTreeUtil
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import org.jetbrains.yaml.psi.YAMLSequenceItem

/**
 * A file or directory created without a mode: the menu offers two modes for the author to pick, shared or owner
 * only, and Fix all never picks one. The mode goes into the module's arguments, or under args when the module line
 * has none, and isn't offered where it would duplicate a mode key, need a line in a flow mapping, or go under args
 * when the module line has a value of its own.
 */
class ModeQuickFixTest : SafetyFixTestBase() {

    private fun assertMode(case: String, afterFile: String, caret: String, fix: String) {
        open("$case.yml", testData("$case.before.yml"))
        val before = findingKinds()
        assertTrue("$case: precondition, RISKY_FILE_PERMISSIONS is shown, found $before", "RISKY_FILE_PERMISSIONS" in before)
        caretOn(caret)
        launch(fix)
        assertEquals(case, testData(afterFile), text)
        assertNoSyntaxErrors(case)
        assertEquals("$case: only RISKY_FILE_PERMISSIONS goes away", before - "RISKY_FILE_PERMISSIONS", findingKinds())
        caretOn(caret)
        assertEquals("$case: no mode is offered once one is set", emptyList<String>(), safetyFixes().filter { it.startsWith("Set mode") })
    }

    fun `test a new file gets the shared mode`() =
        assertMode("mode_copy", "mode_copy.after.yml", "ansible.builtin.copy", FILE_SHARED)

    fun `test a new file gets the owner-only mode`() =
        assertMode("mode_copy", "mode_copy_private.after.yml", "ansible.builtin.copy", FILE_PRIVATE)

    fun `test a new directory gets the shared directory mode`() =
        assertMode("mode_directory", "mode_directory.after.yml", "ansible.builtin.file", DIRECTORY_SHARED)

    fun `test a new directory gets the owner-only directory mode`() =
        assertMode("mode_directory", "mode_directory_private.after.yml", "ansible.builtin.file", DIRECTORY_PRIVATE)

    fun `test a touched file gets a file mode`() =
        assertMode("mode_touch", "mode_touch_private.after.yml", "ansible.builtin.file", FILE_PRIVATE)

    fun `test the mode goes after a trailing comment and before the next task key`() =
        assertMode("mode_trailing_comment", "mode_trailing_comment.after.yml", "ansible.builtin.template", FILE_SHARED)

    fun `test the mode goes under args when the module line has no arguments`() =
        assertMode("mode_args", "mode_args.after.yml", "ansible.builtin.template", FILE_SHARED)

    fun `test a line-editing module that creates its file gets a mode`() =
        assertMode("mode_lineinfile_create", "mode_lineinfile_create.after.yml", "ansible.builtin.lineinfile", FILE_SHARED)

    fun `test the menu offers two file modes, and no fix all`() {
        open("mode_copy.yml", testData("mode_copy.before.yml"))
        caretOn("ansible.builtin.copy")
        assertEquals(listOf(FILE_PRIVATE, FILE_SHARED), safetyFixes())
    }

    fun `test the menu offers two directory modes for a directory`() {
        open("mode_directory.yml", testData("mode_directory.before.yml"))
        caretOn("ansible.builtin.file")
        assertEquals(listOf(DIRECTORY_PRIVATE, DIRECTORY_SHARED), safetyFixes())
    }

    fun `test a directory state in capitals is still a directory`() {
        open("upper.yml", "- name: a\n  ansible.builtin.file:\n    path: /srv/a\n    state: Directory\n")
        caretOn("ansible.builtin.file")
        assertEquals(listOf(DIRECTORY_PRIVATE, DIRECTORY_SHARED), safetyFixes())
    }

    fun `test fix all never picks a mode`() {
        val yaml = "- name: a\n  ansible.builtin.user:\n    name: a\n    password: x\n" +
            "- name: b\n  ansible.builtin.copy:\n    src: b\n    dest: /b\n"
        open("two.yml", yaml)
        caretOn("ansible.builtin.user")
        launch(FIX_ALL)
        assertEquals(yaml.replace("    password: x\n", "    password: x\n  no_log: true\n"), text)
        assertEquals(listOf("RISKY_FILE_PERMISSIONS"), findingKinds())
    }

    private fun assertNoMode(why: String, yaml: String, caret: String) {
        open("negative.yml", yaml)
        assertTrue("$why: precondition, RISKY_FILE_PERMISSIONS is shown", "RISKY_FILE_PERMISSIONS" in findingKinds())
        caretOn(caret)
        assertEquals(why, emptyList<String>(), safetyFixes())
    }

    fun `test a module written as a flow mapping gets no inserted mode`() =
        assertNoMode("flow mapping", "- name: a\n  ansible.builtin.copy: {src: a, dest: /a}\n", "ansible.builtin.copy")

    // Over several lines each key starts its own line, so only the flow mapping itself says a new line would need a
    // comma: without one the file no longer loads.
    fun `test a module written as a flow mapping over several lines gets no inserted mode`() =
        assertNoMode(
            "multi-line flow mapping",
            "- name: a\n  ansible.builtin.copy: {\n      src: a,\n      dest: /a\n    }\n",
            "ansible.builtin.copy",
        )

    // The check never flags a key=value module line (a mode could hide in it), and it can't see what an alias points
    // to, so this asks the planner itself: a mode goes under args only when the module line has no value at all.
    fun `test the planner puts no mode under args when the module line has a value`() {
        val cases = listOf(
            "key=value module line" to "- name: a\n  ansible.builtin.copy: src=a dest=/a\n  args:\n    owner: root\n",
            "alias to a mapping that has a mode" to
                "- name: a\n  ansible.builtin.copy: &shared\n    src: a\n    dest: /a\n    mode: \"0644\"\n" +
                "- name: b\n  ansible.builtin.copy: *shared\n  args:\n    owner: root\n",
        )
        for ((index, case) in cases.withIndex()) {
            val (why, yaml) = case
            open("planner_$index.yml", yaml)
            val task = PsiTreeUtil.findChildrenOfType(myFixture.file, YAMLSequenceItem::class.java).last()
            assertEquals(why, emptyList<String>(), SafetyFixPlanner.fixesFor(task, "RISKY_FILE_PERMISSIONS").map { it.text })
        }
    }

    fun `test a module with no arguments and no args gets no mode`() =
        assertNoMode("no arguments", "- name: a\n  ansible.builtin.copy:\n", "ansible.builtin.copy")

    fun `test an empty mode key is not written a second time`() =
        assertNoMode("empty mode", "- name: a\n  ansible.builtin.copy:\n    src: a\n    dest: /a\n    mode:\n", "ansible.builtin.copy")

    fun `test an empty mode under args is not written a second time`() =
        assertNoMode(
            "empty mode under args",
            "- name: a\n  ansible.builtin.copy:\n    src: a\n    dest: /a\n  args:\n    mode:\n",
            "ansible.builtin.copy",
        )

    fun `test without a license the modes are marked Pro and change nothing`() {
        ProGate.licenseCheck = { false }
        LicenseCache.reset()
        val before = testData("mode_copy.before.yml")
        open("mode_copy.yml", before)
        caretOn("ansible.builtin.copy")
        assertEquals(listOf("$FILE_PRIVATE (Pro)", "$FILE_SHARED (Pro)"), safetyFixes())
        launch("$FILE_SHARED (Pro)")
        assertEquals(before, text)
        assertEquals(1, upsellRequests.size)
    }

    private companion object {
        const val FILE_SHARED = "Set mode: \"0644\" (everyone can read)"
        const val FILE_PRIVATE = "Set mode: \"0600\" (owner only)"
        const val DIRECTORY_SHARED = "Set mode: \"0755\" (everyone can read and enter)"
        const val DIRECTORY_PRIVATE = "Set mode: \"0700\" (owner only)"
    }
}
