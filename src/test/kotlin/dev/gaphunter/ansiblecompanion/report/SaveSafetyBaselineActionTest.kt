package dev.gaphunter.ansiblecompanion.report

import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import dev.gaphunter.ansiblecompanion.licensing.ProUpsell
import dev.gaphunter.ansiblecompanion.report.ReportFixtures.PLAYBOOK
import dev.gaphunter.ansiblecompanion.report.ReportFixtures.ROLE_TASKS
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Saving the baseline is Pro. With a license it writes the project's current findings to the baseline file in the
 * project folder, and the reports exported after it list only what is new. A baseline file that can't be read stops the
 * export with a message instead of a report that quietly ignores it.
 */
class SaveSafetyBaselineActionTest : BasePlatformTestCase() {
    private lateinit var savedLicense: () -> Boolean?
    private lateinit var savedUpsell: (String) -> Unit
    private lateinit var savedRoot: (Project) -> VirtualFile?
    private lateinit var savedChoose: (Project, ReportFormat, VirtualFile) -> Path?
    private lateinit var savedRun: (Project, String, (ProgressIndicator) -> Unit) -> Unit
    private lateinit var savedNotify: (Project, String, NotificationType) -> Unit

    private lateinit var out: Path
    private val upsells = mutableListOf<String>()
    private val notes = mutableListOf<Pair<String, NotificationType>>()

    private val root: VirtualFile get() = ModuleRootManager.getInstance(module).contentRoots.single()

    override fun setUp() {
        super.setUp()
        savedLicense = ProGate.licenseCheck
        savedUpsell = ProUpsell.request
        savedRoot = ReportExport.projectRoot
        savedChoose = ReportExport.chooseDestination
        savedRun = ReportExport.runInBackground
        savedNotify = ReportExport.notify
        out = Files.createTempDirectory("ansible-safety-baseline-test")
        ProGate.licenseCheck = { true }
        LicenseCache.reset()
        ProUpsell.request = { upsells += it }
        ReportExport.projectRoot = { root }
        ReportExport.chooseDestination = { _, format, _ -> out.resolve(format.fileName) }
        ReportExport.runInBackground = { _, _, work -> work(EmptyProgressIndicator()) }
        ReportExport.notify = { _, text, type -> notes += text to type }
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = savedLicense
            ProUpsell.request = savedUpsell
            ReportExport.projectRoot = savedRoot
            ReportExport.chooseDestination = savedChoose
            ReportExport.runInBackground = savedRun
            ReportExport.notify = savedNotify
            LicenseCache.reset()
            out.toFile().deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    private fun event(action: AnAction, context: DataContext = SimpleDataContext.getProjectContext(project)): AnActionEvent =
        TestActionEvent.createTestEvent(action, context)

    private fun menuText(action: AnAction): String = event(action).also { action.update(it) }.presentation.text

    private fun perform(action: AnAction) = action.actionPerformed(event(action))

    private fun baselineText(): String? = root.findChild(SafetyBaseline.FILE_NAME)?.let { VfsUtil.loadText(it) }

    private fun writeBaseline(text: String) {
        WriteAction.run<Exception> {
            val file = root.findChild(SafetyBaseline.FILE_NAME) ?: root.createChildData(this, SafetyBaseline.FILE_NAME)
            VfsUtil.saveText(file, text)
        }
    }

    private fun exportMarkdown(): String {
        notes.clear()
        perform(ExportMarkdownSafetyReportAction())
        return out.resolve("ansible-safety-report.md").readText()
    }

    private fun scanFindings() = ProjectSafetyScan.scan(project, root, "x", null).findings

    fun `test with a license the current findings are saved to the baseline file in the project folder`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        perform(SaveSafetyBaselineAction())
        assertEquals(SafetyBaseline.render(scanFindings()), baselineText())
        assertEquals(2, SafetyBaseline.parse(baselineText()!!.toByteArray()).size)
        assertEquals(
            listOf("Ansible safety baseline saved to .gaphunter-ansible-baseline.json: 2 findings accepted." to NotificationType.INFORMATION),
            notes,
        )
        assertEquals(emptyList<String>(), upsells)
    }

    fun `test a baseline saved right after a purchase is written, and the menu sees the license at once`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        var bought = false
        var calls = 0
        ProGate.licenseCheck = { calls++; bought }
        LicenseCache.reset()
        val action = SaveSafetyBaselineAction()
        assertTrue(menuText(action).endsWith("(Pro)"))
        bought = true
        perform(action)
        assertEquals(emptyList<String>(), upsells)
        assertEquals(SafetyBaseline.render(scanFindings()), baselineText())
        val asked = calls
        assertFalse(menuText(action).endsWith("(Pro)"))
        assertEquals("the menu didn't ask again", asked, calls)
    }

    fun `test a project with nothing to report saves an empty baseline`() {
        myFixture.addFileToProject("roles/web/tasks/clean.yml", ReportFixtures.CLEAN_TASKS)
        perform(SaveSafetyBaselineAction())
        assertEquals(SafetyBaseline.render(emptyList()), baselineText())
        assertEquals(
            listOf("Ansible safety baseline saved to .gaphunter-ansible-baseline.json: no findings to accept." to NotificationType.INFORMATION),
            notes,
        )
    }

    fun `test saving again replaces the earlier baseline`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        writeBaseline("{\"version\":1,\"findings\":[]}")
        perform(SaveSafetyBaselineAction())
        assertEquals(SafetyBaseline.render(scanFindings()), baselineText())
    }

    fun `test after saving, the report lists nothing and says what the baseline accepted`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        perform(SaveSafetyBaselineAction())
        val report = exportMarkdown()
        assertTrue(report, "checked 1 Ansible file and found nothing new to report." in report)
        assertTrue(report, "2 findings accepted in the baseline" in report)
        assertFalse(report, "| 2 | `NO_LOG_PASSWORD` |" in report)
        assertEquals(
            listOf("Ansible safety report written to ansible-safety-report.md: nothing new to report in 1 Ansible file (2 accepted in the baseline)." to NotificationType.INFORMATION),
            notes,
        )
    }

    fun `test a finding added after the baseline is listed as new`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        perform(SaveSafetyBaselineAction())
        myFixture.addFileToProject("site.yml", PLAYBOOK)
        val report = exportMarkdown()
        assertTrue(report, "checked 2 Ansible files and found 2 new findings in 1 of them." in report)
        assertTrue(report, "## site.yml" in report)
        assertFalse(report, "## roles/web/tasks/main.yml" in report)
    }

    fun `test an accepted finding stays accepted when lines above it move`() {
        val file = myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        perform(SaveSafetyBaselineAction())
        WriteAction.run<Exception> { VfsUtil.saveText(file.virtualFile, "# a comment\n\n$ROLE_TASKS") }
        val report = exportMarkdown()
        assertTrue(report, "found nothing new to report." in report)
        assertTrue(report, "2 findings accepted in the baseline" in report)
        assertFalse(report, "no longer in the project" in report)
        // The scan saw the moved lines, so the match above didn't come from the old text.
        assertEquals(listOf(4, 8), ProjectSafetyScan.scan(project, root, "test", null).findings.map { it.line })
    }

    fun `test renaming a task makes its finding new and the accepted one gone`() {
        val file = myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        perform(SaveSafetyBaselineAction())
        WriteAction.run<Exception> { VfsUtil.saveText(file.virtualFile, ROLE_TASKS.replace("set the password", "set the app password")) }
        val report = exportMarkdown()
        assertTrue(report, "found 1 new finding in it." in report)
        assertTrue(report, "1 finding accepted in the baseline" in report)
        assertTrue(report, "1 accepted finding is no longer in the project" in report)
        assertTrue(report, "| 2 | `NO_LOG_PASSWORD` |" in report)
    }

    fun `test a baseline file that can't be read stops the export and leaves an earlier report as it was`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        out.resolve("ansible-safety-report.md").writeText("earlier report\n")
        writeBaseline("{")
        perform(ExportMarkdownSafetyReportAction())
        assertEquals("earlier report\n", out.resolve("ansible-safety-report.md").readText())
        assertEquals(1, notes.size)
        val (text, type) = notes.single()
        assertEquals(NotificationType.ERROR, type)
        assertTrue(text, text.startsWith("The Ansible safety report wasn't written: .gaphunter-ansible-baseline.json isn't valid JSON"))
        assertTrue(text, text.endsWith("Fix the file, or save the baseline again."))
    }

    fun `test a baseline of another version stops the SARIF export too`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        writeBaseline("{\"version\":2,\"findings\":[]}")
        perform(ExportSarifSafetyReportAction())
        assertFalse(out.resolve("ansible-safety-report.sarif").exists())
        assertEquals(NotificationType.ERROR, notes.single().second)
        assertTrue(notes.single().first, "version 2 isn't supported" in notes.single().first)
    }

    fun `test a folder in the baseline file's place is reported and nothing is written`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        myFixture.tempDirFixture.findOrCreateDir(SafetyBaseline.FILE_NAME)
        perform(SaveSafetyBaselineAction())
        assertEquals(1, notes.size)
        val (text, type) = notes.single()
        assertEquals(NotificationType.ERROR, type)
        assertEquals("The Ansible safety baseline couldn't be saved to .gaphunter-ansible-baseline.json: a folder has that name", text)
        assertTrue(root.findChild(SafetyBaseline.FILE_NAME)!!.isDirectory)
    }

    fun `test saving right after an edit accepts the edited task, not its old text`() {
        val file = myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        exportMarkdown()
        WriteAction.run<Exception> { VfsUtil.saveText(file.virtualFile, ROLE_TASKS.replace("set the password", "set the app password")) }
        perform(SaveSafetyBaselineAction())
        val saved = baselineText().orEmpty()
        assertTrue(saved, "\"task\": \"set the app password\"" in saved)
        assertFalse(saved, "\"task\": \"set the password\"" in saved)
    }

    fun `test in a folder on disk the baseline is saved there and read back fresh`() {
        val disk = Files.createDirectories(out.resolve("project"))
        val diskRoot = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(disk)!!
        ReportExport.projectRoot = { diskRoot }
        perform(SaveSafetyBaselineAction())
        assertEquals(SafetyBaseline.render(emptyList()), disk.resolve(SafetyBaseline.FILE_NAME).readText())

        disk.resolve(SafetyBaseline.FILE_NAME).writeText(
            "{\"version\":1,\"findings\":[{\"path\":\"a.yml\",\"check\":\"RISKY_OCTAL\",\"module\":\"file\",\"task\":\"t\"}]}",
        )
        val report = exportMarkdown()
        assertTrue(report, "1 accepted finding is no longer in the project" in report)
    }

    private fun assertMarkedProAndAsks(why: String) {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        val action = SaveSafetyBaselineAction()
        assertEquals(why, "Save Findings as Baseline (Pro)", menuText(action))
        perform(action)
        assertEquals(why, listOf(ReportExport.UPSELL_BASELINE), upsells)
        assertTrue(why, "Ansible Companion Pro" in upsells.single())
        assertNull("$why: nothing written", root.findChild(SafetyBaseline.FILE_NAME))
        assertEquals("$why: no notification", emptyList<Pair<String, NotificationType>>(), notes)
    }

    fun `test without a license the action is marked Pro, opens the license dialog and writes nothing`() {
        ProGate.licenseCheck = { false }
        LicenseCache.reset()
        assertMarkedProAndAsks("no license")
    }

    fun `test while the license service isn't ready the action is marked Pro`() {
        ProGate.licenseCheck = { null }
        LicenseCache.reset()
        assertMarkedProAndAsks("license unknown")
    }

    fun `test a license check that throws marks the action Pro`() {
        ProGate.licenseCheck = { throw IllegalStateException("facade broke") }
        LicenseCache.reset()
        assertMarkedProAndAsks("license check failed")
    }

    fun `test with a license the action carries no Pro mark, and the license is asked again when it runs`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        val action = SaveSafetyBaselineAction()
        assertEquals("Save Findings as Baseline", menuText(action))
        ProGate.licenseCheck = { false }
        perform(action)
        assertEquals(1, upsells.size)
        assertNull(root.findChild(SafetyBaseline.FILE_NAME))
    }

    fun `test the IDE notification shows a message as plain text, never as markup`() {
        val notification = ReportExport.notificationOf("<b>x</b> & <a href=\"https://example.com\">y</a>.md", NotificationType.ERROR)
        assertEquals("&lt;b&gt;x&lt;/b&gt; &amp; &lt;a href=&quot;https://example.com&quot;&gt;y&lt;/a&gt;.md", notification.content)
        assertEquals(NotificationType.ERROR, notification.type)
        assertEquals("Ansible Companion", notification.groupId)
    }

    fun `test without a project the action is hidden and does nothing`() {
        ProGate.licenseCheck = { false }
        LicenseCache.reset()
        val action = SaveSafetyBaselineAction()
        val event = event(action, DataContext.EMPTY_CONTEXT)
        action.update(event)
        assertFalse(event.presentation.isEnabledAndVisible)
        action.actionPerformed(event)
        assertEquals(emptyList<String>(), upsells)
        assertEquals(emptyList<Pair<String, NotificationType>>(), notes)
    }

    fun `test a project without a folder is told so`() {
        ReportExport.projectRoot = { null }
        perform(SaveSafetyBaselineAction())
        assertEquals(
            listOf("The Ansible safety baseline needs a project folder." to NotificationType.WARNING),
            notes,
        )
    }
}
