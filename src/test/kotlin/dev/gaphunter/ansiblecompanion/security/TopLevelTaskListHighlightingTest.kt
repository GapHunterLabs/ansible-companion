package dev.gaphunter.ansiblecompanion.security

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate

/**
 * Which top-level lists the safety checks read, through the real annotator, a real file path and a license. A
 * top-level list is a list of tasks unless its items are plays, whatever folder the file sits in: a task file a
 * playbook includes (`include_tasks: common.yml`) often sits next to the playbook, not in a `tasks` folder.
 */
class TopLevelTaskListHighlightingTest : BasePlatformTestCase() {
    private lateinit var savedLicense: () -> Boolean?

    override fun setUp() {
        super.setUp()
        savedLicense = ProGate.licenseCheck
        ProGate.licenseCheck = { true }
        LicenseCache.reset()
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = savedLicense
            LicenseCache.reset()
        } finally {
            super.tearDown()
        }
    }

    private fun passwordWarnings(path: String, text: String): List<String> {
        val file = myFixture.addFileToProject(path, text.trimIndent() + "\n")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        return myFixture.doHighlighting().mapNotNull { it.description }.filter { "CVE-2021-20191" in it }
    }

    private val userTask = """
        - name: Add the deploy user
          ansible.builtin.user:
            name: deploy
            password: "{{ deploy_password_hash }}"
    """

    fun `test a task file next to its playbook is checked`() {
        assertEquals(1, passwordWarnings("playbooks/common.yml", userTask).size)
    }

    fun `test a task file found by its content is checked`() {
        assertEquals(1, passwordWarnings("deploy/add_user.yml", userTask).size)
    }

    fun `test a role task file is still checked`() {
        assertEquals(1, passwordWarnings("roles/web/tasks/main.yml", userTask).size)
    }

    fun `test a handler file is still checked`() {
        assertEquals(1, passwordWarnings("roles/web/handlers/main.yml", userTask).size)
    }

    fun `test a task inside a play is still checked, and the play itself is not`() {
        val playbook = """
            - name: Web servers
              hosts: web
              become: true
              tasks:
                - name: Add the deploy user
                  ansible.builtin.user:
                    name: deploy
                    password: "{{ deploy_password_hash }}"
        """
        assertEquals(1, passwordWarnings("playbooks/site.yml", playbook).size)
        assertEquals("a playbook below a folder named tasks", 1, passwordWarnings("tasks/infra/playbooks/site.yml", playbook).size)
    }

    fun `test a task with no_log is not flagged in a task file next to its playbook`() {
        val quiet = """
            - name: Add the deploy user
              ansible.builtin.user:
                name: deploy
                password: "{{ deploy_password_hash }}"
              no_log: true
        """
        assertEquals(0, passwordWarnings("playbooks/common.yml", quiet).size)
    }

    fun `test a list in a file that is not recognized as Ansible is not checked`() {
        // Read as a task, this item would be flagged; neither its folder nor its content says Ansible.
        assertEquals(0, passwordWarnings("docs/users.yml", "- user:\n    name: deploy\n    password: secret\n").size)
    }
}
