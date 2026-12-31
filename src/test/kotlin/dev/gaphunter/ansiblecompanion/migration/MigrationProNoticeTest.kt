package dev.gaphunter.ansiblecompanion.migration

import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.MigrationProNotice
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import java.util.Collections

/**
 * Without a license the migration check reports nothing in the editor, so one notification says it exists: the first
 * time a project uses a deprecated fact variable, once per project and plugin version.
 */
class MigrationProNoticeTest : BasePlatformTestCase() {
    private val shown: MutableList<Notification> = Collections.synchronizedList(mutableListOf())
    private lateinit var savedLicense: () -> Boolean?
    private lateinit var savedLegacy: () -> Boolean
    private lateinit var savedVersion: () -> String

    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(AnsibleLegacyFactVariableInspection::class.java)
        savedLicense = ProGate.licenseCheck
        savedLegacy = ProGate.legacyCheck
        savedVersion = MigrationProNotice.pluginVersion
        ProGate.licenseCheck = { false }
        ProGate.legacyCheck = { false }
        LicenseCache.reset()
        MigrationProNotice.reset(project)
        project.messageBus.connect(testRootDisposable)
            .subscribe(Notifications.TOPIC, object : Notifications {
                override fun notify(notification: Notification) {
                    if (notification.groupId == "Ansible Companion" && "ansible-core 2.20" in notification.content) {
                        shown += notification
                    }
                }
            })
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = savedLicense
            ProGate.legacyCheck = savedLegacy
            MigrationProNotice.pluginVersion = savedVersion
            LicenseCache.reset()
            MigrationProNotice.reset(project)
        } finally {
            super.tearDown()
        }
    }

    private val legacy = "- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_hostname }}\"\n  when: true\n"
    private val modern = "- name: a\n  ansible.builtin.debug:\n    msg: \"{{ ansible_facts.hostname }}\"\n  when: true\n"

    /** Highlights the file and returns how many migration problems the editor shows in it. */
    private fun highlight(path: String, text: String): Int {
        val file = myFixture.addFileToProject(path, text)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        return myFixture.doHighlighting().count { it.description?.contains("top-level fact variable") == true }
    }

    fun `test without a license one notice says the check exists`() {
        assertEquals("nothing in the editor without a license", 0, highlight("roles/web/tasks/main.yml", legacy))
        assertEquals(1, shown.size)
        val notice = shown.single()
        assertTrue(notice.content, "'ansible_hostname'" in notice.content)
        assertEquals(listOf("Try Pro"), notice.actions.map { it.templatePresentation.text })
    }

    fun `test the notice shows once per project and version`() {
        highlight("roles/web/tasks/main.yml", legacy)
        highlight("roles/db/tasks/main.yml", legacy)
        highlight("playbooks/site_tasks.yml", legacy)
        assertEquals(1, shown.size)
    }

    fun `test a new plugin version shows it once more`() {
        MigrationProNotice.pluginVersion = { "1.0.0" }
        highlight("roles/web/tasks/main.yml", legacy)
        highlight("roles/db/tasks/main.yml", legacy)
        MigrationProNotice.pluginVersion = { "1.0.1" }
        highlight("roles/app/tasks/main.yml", legacy)
        highlight("roles/cache/tasks/main.yml", legacy)
        assertEquals(2, shown.size)
    }

    fun `test no notice for a project that uses no deprecated fact variable`() {
        highlight("roles/web/tasks/main.yml", modern)
        assertEquals(0, shown.size)
    }

    fun `test no notice for a YAML file that isn't Ansible`() {
        highlight("deploy/deployment.yml", "apiVersion: v1\nkind: ConfigMap\ndata:\n  note: \"{{ ansible_hostname }}\"\n")
        assertEquals(0, shown.size)
    }

    fun `test with a license the check runs and there is no notice`() {
        ProGate.licenseCheck = { true }
        assertEquals(1, highlight("roles/web/tasks/main.yml", legacy))
        assertEquals(0, shown.size)
    }

    fun `test no notice while the license service hasn't answered yet`() {
        ProGate.licenseCheck = { null }
        assertEquals("nothing in the editor either", 0, highlight("roles/web/tasks/main.yml", legacy))
        assertEquals(0, shown.size)
    }

    fun `test a license confirmed late never gets the notice`() {
        var ready = false
        ProGate.licenseCheck = { if (ready) true else null }
        highlight("roles/web/tasks/main.yml", legacy)
        ready = true
        assertEquals("the check runs once the license is confirmed", 1, highlight("roles/db/tasks/main.yml", legacy))
        assertEquals(0, shown.size)
    }

    fun `test the notice shows once the license service answers no`() {
        var ready = false
        ProGate.licenseCheck = { if (ready) false else null }
        highlight("roles/web/tasks/main.yml", legacy)
        assertEquals("not yet", 0, shown.size)
        ready = true
        highlight("roles/db/tasks/main.yml", legacy)
        assertEquals("the wait for an answer didn't use up the one notice", 1, shown.size)
    }

    fun `test no notice when the license check fails`() {
        ProGate.licenseCheck = { throw IllegalStateException("facade broke") }
        assertEquals("nothing in the editor either", 0, highlight("roles/web/tasks/main.yml", legacy))
        assertEquals(0, shown.size)
    }

    fun `test an installation that kept the check runs it with no notice`() {
        ProGate.legacyCheck = { true }
        assertEquals(1, highlight("roles/web/tasks/main.yml", legacy))
        assertEquals(0, shown.size)
    }
}
