package dev.gaphunter.ansiblecompanion.report

import com.google.gson.JsonParser
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.MigrationProNotice
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import dev.gaphunter.ansiblecompanion.licensing.ProUpsell
import dev.gaphunter.ansiblecompanion.report.ReportFixtures.ROLE_TASKS
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * The two export actions are Pro. Without a license they are marked "(Pro)", open the license dialog and write nothing;
 * the license is asked again when one runs. With one, the report goes where the user chose, after the scan: a canceled
 * scan or a save dialog closed without a choice writes nothing, and a file that can't be written is reported.
 */
class ExportSafetyReportActionTest : BasePlatformTestCase() {
    private lateinit var savedLicense: () -> Boolean?
    private lateinit var savedUpsell: (String) -> Unit
    private lateinit var savedRoot: (Project) -> VirtualFile?
    private lateinit var savedChoose: (Project, ReportFormat, VirtualFile) -> Path?
    private lateinit var savedRun: (Project, String, (ProgressIndicator) -> Unit) -> Unit
    private lateinit var savedNotify: (Project, String, NotificationType) -> Unit

    private lateinit var out: Path
    private val upsells = mutableListOf<String>()
    private val chosen = mutableListOf<ReportFormat>()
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
        out = Files.createTempDirectory("ansible-safety-report-test")
        ProGate.licenseCheck = { true }
        LicenseCache.reset()
        ProUpsell.request = { upsells += it }
        ReportExport.projectRoot = { root }
        ReportExport.chooseDestination = { _, format, _ ->
            chosen += format
            out.resolve(format.fileName)
        }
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

    private fun withLicense(check: () -> Boolean?) {
        ProGate.licenseCheck = check
        LicenseCache.reset()
    }

    private fun event(action: AnAction, context: DataContext = SimpleDataContext.getProjectContext(project)): AnActionEvent =
        TestActionEvent.createTestEvent(action, context)

    private fun menuText(action: AnAction): String = event(action).also { action.update(it) }.presentation.text

    private fun perform(action: AnAction) = action.actionPerformed(event(action))

    private fun expectedReport(format: ReportFormat): String =
        format.render(ProjectSafetyScan.scan(project, root, MigrationProNotice.builtVersion(), null))

    fun `test with a license the Markdown report is written where the user chose`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)

        perform(ExportMarkdownSafetyReportAction())

        val written = out.resolve("ansible-safety-report.md")
        assertEquals(expectedReport(ReportFormat.MARKDOWN), written.readText())
        assertTrue(written.readText(), "| 2 | `NO_LOG_PASSWORD` |" in written.readText())
        assertEquals(listOf(ReportFormat.MARKDOWN), chosen)
        assertEquals(
            listOf("Ansible safety report written to ansible-safety-report.md: 2 findings in 1 Ansible file." to NotificationType.INFORMATION),
            notes,
        )
        assertEquals(emptyList<String>(), upsells)
    }

    fun `test with a license the SARIF report is written where the user chose`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        myFixture.addFileToProject("roles/web/tasks/clean.yml", ReportFixtures.CLEAN_TASKS)

        perform(ExportSarifSafetyReportAction())

        val written = out.resolve("ansible-safety-report.sarif")
        assertEquals(expectedReport(ReportFormat.SARIF), written.readText())
        val results = JsonParser.parseString(written.readText()).asJsonObject.getAsJsonArray("runs")[0].asJsonObject.getAsJsonArray("results")
        assertEquals(2, results.size())
        assertEquals(listOf(ReportFormat.SARIF), chosen)
        assertEquals(
            listOf("Ansible safety report written to ansible-safety-report.sarif: 2 findings in 1 of 2 Ansible files." to NotificationType.INFORMATION),
            notes,
        )
    }

    fun `test the notification says when there is nothing to report or nothing to check`() {
        myFixture.addFileToProject("roles/web/tasks/clean.yml", ReportFixtures.CLEAN_TASKS)
        perform(ExportMarkdownSafetyReportAction())
        val roles = myFixture.tempDirFixture.getFile("roles")!!
        WriteAction.run<Exception> { roles.delete(this) }
        perform(ExportMarkdownSafetyReportAction())
        assertEquals(
            listOf(
                "Ansible safety report written to ansible-safety-report.md: nothing to report in 1 Ansible file." to NotificationType.INFORMATION,
                "Ansible safety report written to ansible-safety-report.md: no Ansible files under the project folder." to NotificationType.INFORMATION,
            ),
            notes,
        )
    }

    private fun assertMarkedProAndAsks(why: String) {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        for (action in listOf(ExportMarkdownSafetyReportAction(), ExportSarifSafetyReportAction())) {
            assertTrue("$why: ${menuText(action)}", menuText(action).endsWith(" (Pro)"))
            perform(action)
        }
        assertEquals("$why: one license dialog per action", 2, upsells.size)
        assertTrue(why, upsells.all { "Ansible Companion Pro" in it })
        assertEquals("$why: no save dialog", emptyList<ReportFormat>(), chosen)
        assertEquals("$why: nothing written", emptyList<Path>(), out.listDirectoryEntries())
        assertEquals("$why: no notification", emptyList<Pair<String, NotificationType>>(), notes)
    }

    fun `test without a license the actions are marked Pro, open the license dialog and write nothing`() {
        withLicense { false }
        assertMarkedProAndAsks("no license")
    }

    fun `test while the license service isn't ready the actions are marked Pro`() {
        withLicense { null }
        assertMarkedProAndAsks("license unknown")
    }

    fun `test a license check that throws marks the actions Pro`() {
        withLicense { throw IllegalStateException("facade broke") }
        assertMarkedProAndAsks("license check failed")
    }

    fun `test with a license the actions carry no Pro mark`() {
        assertEquals("Export as Markdown...", menuText(ExportMarkdownSafetyReportAction()))
        assertEquals("Export as SARIF...", menuText(ExportSarifSafetyReportAction()))
    }

    fun `test the license is asked again when the action runs, not only when the menu is drawn`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        val action = ExportMarkdownSafetyReportAction()
        assertEquals("Export as Markdown...", menuText(action))
        ProGate.licenseCheck = { false }
        perform(action)
        assertEquals(1, upsells.size)
        assertEquals(emptyList<Path>(), out.listDirectoryEntries())
    }

    fun `test a report exported right after a purchase is written, and the menu sees the license at once`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        var bought = false
        var calls = 0
        withLicense { calls++; bought }
        val action = ExportMarkdownSafetyReportAction()
        assertEquals("Export as Markdown... (Pro)", menuText(action))
        bought = true
        perform(action)
        assertEquals(emptyList<String>(), upsells)
        assertTrue(out.resolve("ansible-safety-report.md").toFile().isFile)
        val asked = calls
        assertEquals("Export as Markdown...", menuText(action))
        assertEquals("the menu didn't ask again", asked, calls)
    }

    fun `test closing the save dialog without a choice writes nothing`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        ReportExport.chooseDestination = { _, _, _ -> null }
        perform(ExportMarkdownSafetyReportAction())
        assertEquals(emptyList<Path>(), out.listDirectoryEntries())
        assertEquals(emptyList<Pair<String, NotificationType>>(), notes)
        assertEquals(emptyList<String>(), upsells)
    }

    fun `test a canceled scan writes nothing and leaves an earlier report as it was`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        out.resolve("ansible-safety-report.md").writeText("earlier report\n")
        var canceledSeen = false
        ReportExport.runInBackground = { _, _, work ->
            try {
                work(EmptyProgressIndicator().apply { cancel() })
            } catch (e: ProcessCanceledException) {
                canceledSeen = true
            }
        }
        perform(ExportMarkdownSafetyReportAction())
        assertTrue("the scan saw the cancel", canceledSeen)
        assertEquals("earlier report\n", out.resolve("ansible-safety-report.md").readText())
        assertEquals(emptyList<Pair<String, NotificationType>>(), notes)
    }

    fun `test an earlier report at the chosen place is replaced`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        out.resolve("ansible-safety-report.md").writeText("earlier report\n")
        perform(ExportMarkdownSafetyReportAction())
        assertEquals(expectedReport(ReportFormat.MARKDOWN), out.resolve("ansible-safety-report.md").readText())
    }

    fun `test a place that can't be written is reported, not thrown`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        ReportExport.chooseDestination = { _, _, _ -> out }
        perform(ExportMarkdownSafetyReportAction())
        assertEquals(1, notes.size)
        val (text, type) = notes.single()
        assertEquals(NotificationType.ERROR, type)
        assertTrue(text, text.startsWith("The Ansible safety report couldn't be written to $out: "))
    }

    fun `test without a project the actions are hidden and do nothing`() {
        withLicense { false }
        for (action in listOf(ExportMarkdownSafetyReportAction(), ExportSarifSafetyReportAction())) {
            val event = event(action, DataContext.EMPTY_CONTEXT)
            action.update(event)
            assertFalse(event.presentation.isEnabledAndVisible)
            action.actionPerformed(event)
        }
        assertEquals(emptyList<String>(), upsells)
        assertEquals(emptyList<ReportFormat>(), chosen)
    }

    fun `test a project without a folder is told so and asked nothing`() {
        ReportExport.projectRoot = { null }
        perform(ExportMarkdownSafetyReportAction())
        assertEquals(emptyList<ReportFormat>(), chosen)
        assertEquals(
            listOf("The Ansible safety report needs a project folder to scan." to NotificationType.WARNING),
            notes,
        )
    }

    fun `test the report actions and the baseline action are in the Tools menu`() {
        val manager = ActionManager.getInstance()
        assertTrue(manager.getAction("AnsibleCompanion.ExportSafetyReportMarkdown") is ExportMarkdownSafetyReportAction)
        assertTrue(manager.getAction("AnsibleCompanion.ExportSafetyReportSarif") is ExportSarifSafetyReportAction)
        assertTrue(manager.getAction("AnsibleCompanion.SaveSafetyBaseline") is SaveSafetyBaselineAction)
        val group = manager.getAction("AnsibleCompanion.SafetyReport") as DefaultActionGroup
        assertEquals(
            listOf("AnsibleCompanion.ExportSafetyReportMarkdown", "AnsibleCompanion.ExportSafetyReportSarif", "AnsibleCompanion.SaveSafetyBaseline"),
            group.getChildActionsOrStubs().map { manager.getId(it) },
        )
        val tools = manager.getAction("ToolsMenu") as DefaultActionGroup
        assertTrue("the group is in Tools", tools.getChildActionsOrStubs().any { manager.getId(it) == "AnsibleCompanion.SafetyReport" })
    }
}
