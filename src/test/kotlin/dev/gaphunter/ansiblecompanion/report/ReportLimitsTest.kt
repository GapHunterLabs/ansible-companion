package dev.gaphunter.ansiblecompanion.report

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import dev.gaphunter.ansiblecompanion.report.ReportFixtures.ROLE_TASKS
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * What the report and the baseline say about what they can't cover: a YAML file the IDE doesn't read is named wherever
 * the result is shown, and its accepted findings aren't called gone; a task with no name can't be accepted, because
 * nothing would tell it from another one; and a baseline too big to be read back isn't written. A baseline being edited
 * in the IDE is used as it is on screen.
 */
class ReportLimitsTest : BasePlatformTestCase() {
    private val restore = mutableListOf<() -> Unit>()
    private lateinit var out: Path
    private val notes = mutableListOf<Pair<String, NotificationType>>()
    private val root: VirtualFile get() = ModuleRootManager.getInstance(module).contentRoots.single()

    override fun setUp() {
        super.setUp()
        val license = ProGate.licenseCheck
        val folder = ReportExport.projectRoot
        val choose = ReportExport.chooseDestination
        val run = ReportExport.runInBackground
        val notify = ReportExport.notify
        restore += {
            ProGate.licenseCheck = license
            ReportExport.projectRoot = folder
            ReportExport.chooseDestination = choose
            ReportExport.runInBackground = run
            ReportExport.notify = notify
            LicenseCache.reset()
        }
        out = Files.createTempDirectory("ansible-report-limits-test")
        ProGate.licenseCheck = { true }
        LicenseCache.reset()
        ReportExport.projectRoot = { root }
        ReportExport.chooseDestination = { _, format, _ -> out.resolve(format.fileName) }
        ReportExport.runInBackground = { _, _, work -> work(EmptyProgressIndicator()) }
        ReportExport.notify = { _, text, type -> notes += text to type }
    }

    override fun tearDown() {
        try {
            restore.forEach { it() }
            out.toFile().deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    private fun perform(action: AnAction) =
        action.actionPerformed(TestActionEvent.createTestEvent(action, SimpleDataContext.getProjectContext(project)))

    private fun note(action: AnAction): String {
        notes.clear()
        perform(action)
        return notes.single().first
    }

    private fun exportMarkdown(): String {
        notes.clear()
        perform(ExportMarkdownSafetyReportAction())
        return out.resolve("ansible-safety-report.md").readText()
    }

    private fun exportSarif(): JsonObject {
        notes.clear()
        perform(ExportSarifSafetyReportAction())
        return JsonParser.parseString(out.resolve("ansible-safety-report.sarif").readText()).asJsonObject.getAsJsonArray("runs").single().asJsonObject
    }

    private fun baselineText(): String? = root.findChild(SafetyBaseline.FILE_NAME)?.let { VfsUtil.loadText(it) }

    private fun setText(path: String, text: String) =
        WriteAction.run<Exception> { VfsUtil.saveText(root.findFileByRelativePath(path)!!, text) }

    /** Over the IDE's size limit for code insight (2,500 KB by default), so the IDE doesn't read it as YAML. */
    private val huge = ROLE_TASKS + "# filler\n".repeat(300_000)

    // ---------- a YAML file that wasn't checked ----------

    fun `test the Markdown report names each file that wasn't checked`() {
        myFixture.addFileToProject("roles/web/tasks/clean.yml", ReportFixtures.CLEAN_TASKS)
        myFixture.addFileToProject("roles/web/tasks/huge.yml", huge)
        val one = exportMarkdown()
        assertTrue(
            one,
            "\n\n1 YAML file wasn't checked because the IDE doesn't read it as YAML (a file over its size limit is one reason):\n\n" +
                "- `roles/web/tasks/huge.yml`\n\n| Check |" in one,
        )
        myFixture.addFileToProject("roles/db/tasks/huge.yml", huge)
        val two = exportMarkdown()
        assertTrue(
            two,
            "\n\n2 YAML files weren't checked because the IDE doesn't read them as YAML (a file over its size limit is one reason):\n\n" +
                "- `roles/db/tasks/huge.yml`\n- `roles/web/tasks/huge.yml`\n\n| Check |" in two,
        )
    }

    fun `test the SARIF log names each file that wasn't checked, as a warning of the run`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        myFixture.addFileToProject("roles/web tier/tasks/huge.yml", huge)
        val run = exportSarif()
        val invocation = run.getAsJsonArray("invocations").single().asJsonObject
        assertTrue("the run itself went well", invocation.get("executionSuccessful").asBoolean)
        val notification = invocation.getAsJsonArray("toolExecutionNotifications").single().asJsonObject
        assertEquals("warning", notification.get("level").asString)
        val message = notification.getAsJsonObject("message").get("text").asString
        assertTrue(message, message.startsWith("This YAML file wasn't checked because the IDE doesn't read it as YAML"))
        val artifact = notification.getAsJsonArray("locations").single().asJsonObject
            .getAsJsonObject("physicalLocation").getAsJsonObject("artifactLocation")
        assertEquals("roles/web%20tier/tasks/huge.yml", artifact.get("uri").asString)
        assertEquals("%SRCROOT%", artifact.get("uriBaseId").asString)
        assertEquals("the findings of the other files are still there", 2, run.getAsJsonArray("results").size())
    }

    fun `test a SARIF log of a project checked in full has no notice of files left out`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        assertFalse(exportSarif().has("invocations"))
    }

    fun `test the notification names the files that weren't checked, and counts the rest`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        val start = "Ansible safety report written to ansible-safety-report.md: 2 findings in 1 Ansible file."
        assertEquals("with none left out it says nothing more", start, note(ExportMarkdownSafetyReportAction()))
        myFixture.addFileToProject("roles/a/tasks/huge.yml", huge)
        assertEquals("$start 1 YAML file wasn't checked: roles/a/tasks/huge.yml.", note(ExportMarkdownSafetyReportAction()))
        for (role in listOf("b", "c")) myFixture.addFileToProject("roles/$role/tasks/huge.yml", huge)
        assertEquals(
            "$start 3 YAML files weren't checked: roles/a/tasks/huge.yml, roles/b/tasks/huge.yml, roles/c/tasks/huge.yml.",
            note(ExportMarkdownSafetyReportAction()),
        )
        myFixture.addFileToProject("roles/d/tasks/huge.yml", huge)
        assertEquals(
            "$start 4 YAML files weren't checked: roles/a/tasks/huge.yml, roles/b/tasks/huge.yml, roles/c/tasks/huge.yml and 1 more.",
            note(ExportMarkdownSafetyReportAction()),
        )
    }

    fun `test a project with nothing but a file that wasn't checked says so`() {
        myFixture.addFileToProject("roles/a/tasks/huge.yml", huge)
        assertEquals(
            "Ansible safety report written to ansible-safety-report.md: no Ansible files under the project folder. " +
                "1 YAML file wasn't checked: roles/a/tasks/huge.yml.",
            note(ExportMarkdownSafetyReportAction()),
        )
    }

    fun `test saving the baseline names the files whose findings it can't hold`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        myFixture.addFileToProject("roles/a/tasks/huge.yml", huge)
        assertEquals(
            "Ansible safety baseline saved to .gaphunter-ansible-baseline.json: 2 findings accepted. " +
                "1 YAML file wasn't checked: roles/a/tasks/huge.yml.",
            note(SaveSafetyBaselineAction()),
        )
    }

    fun `test an accepted finding in a file that wasn't checked isn't called gone`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS)
        myFixture.addFileToProject("roles/db/tasks/main.yml", ROLE_TASKS)
        perform(SaveSafetyBaselineAction())
        WriteAction.run<Exception> {
            root.findFileByRelativePath("roles/web/tasks/main.yml")!!.delete(this)
            root.findFileByRelativePath("roles/db/tasks/main.yml")!!.delete(this)
        }
        myFixture.addFileToProject("roles/web/tasks/main.yml", huge)
        val report = exportMarkdown()
        assertTrue("precondition\n$report", "1 YAML file wasn't checked" in report)
        assertTrue("only the two of the file that was deleted\n$report", "2 accepted findings are no longer in the project" in report)
        val properties = exportSarif().getAsJsonObject("properties")
        assertEquals(2, properties.get("goneFindings").asInt)
        assertEquals(0, properties.get("acceptedFindings").asInt)
    }

    // ---------- names that a Markdown viewer would turn into links ----------

    fun `test a path or a message with a web address stays plain text`() {
        fun finding(path: String, message: String) = ProjectFinding(path, 2, 3, "NO_LOG_VAULT_INCLUDE", message)
        fun render(path: String, message: String) =
            MarkdownSafetyReport.render(ProjectSafetyScan.scan(project, root, "1.2.3", null).copy(filesChecked = 1, findings = listOf(finding(path, message))))
        // GitHub links these even with a backslash in them; it doesn't inside a code span.
        for (name in listOf("www.example.com", "WWW.example.com", "https://example.com", "HTTP://example.com", "bob@example.com", "octo/repo#12")) {
            val text = render("roles/$name/tasks/main.yml", "This task loads '$name/v.yml' here.")
            assertTrue(text, "\n## `roles/$name/tasks/main.yml`\n" in text)
            assertTrue(text, "| This task loads '`$name/v.yml`' here. |\n" in text)
        }
        val spaced = render("my www.example.com files/tasks/main.yml", "x")
        assertTrue(spaced, "\n## my `www.example.com` files/tasks/main.yml\n" in spaced)
        val tricky = render("roles/a|b www.x`y/z|w/tasks/main.yml", "see https://a.b/`c`|d")
        assertTrue(tricky, "\n## roles/a\\|b `www.x`\\`y/z\\|w/tasks/main.yml\n" in tricky)
        assertTrue(tricky, "| see `https://a.b/`\\`c\\`\\|d |\n" in tricky)
        for (plain in listOf("roles/web/tasks/main.yml", "roles/c#/tasks/main.yml", "roles/wwwroot/tasks/main.yml", "roles/a:/b/tasks/main.yml")) {
            assertFalse("no code span where there is no address", "\n## `" in render(plain, "x"))
        }
    }

    // ---------- tasks with no name ----------

    private fun user(name: String) = "- ansible.builtin.user:\n    name: $name\n    password: \"{{ ${name}_pw }}\"\n"

    fun `test a finding of a task with no name isn't accepted, stays in the report, and saving says why`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", ROLE_TASKS + user("alice"))
        assertEquals(
            "Ansible safety baseline saved to .gaphunter-ansible-baseline.json: 2 findings accepted. " +
                "1 finding wasn't accepted because its task has no name: name the task and save again.",
            note(SaveSafetyBaselineAction()),
        )
        assertEquals(2, SafetyBaseline.parse(baselineText()!!.toByteArray()).size)
        val report = exportMarkdown()
        assertTrue(report, "found 1 new finding in it." in report)
        assertTrue(report, "| 9 | `NO_LOG_PASSWORD` |" in report)
        assertFalse(report, "no longer in the project" in report)
    }

    fun `test a password a new unnamed task exposes is reported after the earlier unnamed one is removed`() {
        myFixture.addFileToProject("roles/web/tasks/main.yml", user("alice"))
        assertEquals(
            "Ansible safety baseline saved to .gaphunter-ansible-baseline.json: no findings accepted. " +
                "1 finding wasn't accepted because its task has no name: name the task and save again.",
            note(SaveSafetyBaselineAction()),
        )
        setText("roles/web/tasks/main.yml", user("root"))
        val report = exportMarkdown()
        assertTrue(report, "found 1 new finding in it." in report)
    }

    fun `test several findings of tasks with an empty or blank name are counted, one by one`() {
        val apt = "  ansible.builtin.apt:\n    name: nginx\n    state: latest\n"
        myFixture.addFileToProject("roles/web/tasks/main.yml", "- name:\n$apt- name: \"\"\n$apt- name: \"  \"\n$apt- name: \" x \"\n$apt")
        assertEquals(
            "Ansible safety baseline saved to .gaphunter-ansible-baseline.json: 1 finding accepted. " +
                "3 findings weren't accepted because their tasks have no name: name each task and save again.",
            note(SaveSafetyBaselineAction()),
        )
        assertTrue("found 3 new findings in it." in exportMarkdown())
    }

    fun `test a name from an alias or a merge is a name`() {
        val apt = "  ansible.builtin.apt:\n    name: nginx\n    state: latest\n"
        myFixture.addFileToProject(
            "roles/web/tasks/main.yml",
            "- name: &title install nginx\n$apt- name: *title\n$apt- <<: &shared\n    name: from a merge\n$apt",
        )
        assertEquals(
            "Ansible safety baseline saved to .gaphunter-ansible-baseline.json: 3 findings accepted.",
            note(SaveSafetyBaselineAction()),
        )
        assertEquals(
            listOf("from a merge", "install nginx", "install nginx"),
            SafetyBaseline.parse(baselineText()!!.toByteArray()).map { it.task }.sorted(),
        )
    }

    fun `test a baseline file with an entry for a task with no name is rejected`() {
        for (task in listOf("", " ")) {
            try {
                SafetyBaseline.parse("{\"version\":1,\"findings\":[{\"path\":\"a.yml\",\"check\":\"X\",\"module\":\"file\",\"task\":\"$task\"}]}".toByteArray())
                fail("accepted '$task'")
            } catch (e: InvalidBaselineException) {
                assertTrue(e.message, "findings[0].task is empty: only a task with a name can be in the baseline" in e.message!!)
            }
        }
    }

    // ---------- the size limit ----------

    private fun findings(count: Int) = (1..count).map {
        ProjectFinding("roles/service_$it/tasks/main.yml", 2, 3, "RISKY_FILE_PERMISSIONS", "m", "ansible.builtin.template", "render the configuration of service $it")
    }

    fun `test a baseline too big to be read back isn't saved, and the one there stays`() {
        myFixture.addFileToProject(SafetyBaseline.FILE_NAME, "earlier")
        try {
            SafetyBaseline.save(root, findings(60_000))
            fail("saved ${baselineText()?.length} characters")
        } catch (e: java.io.IOException) {
            assertEquals("it would be over 8 MB, and a baseline that big can't be read back", e.message)
        }
        assertEquals("earlier", baselineText())
    }

    fun `test a baseline of exactly the limit is saved and read back, and one byte more isn't`() {
        val one = findings(1).single()
        fun padded(size: Int): ProjectFinding {
            val room = size - SafetyBaseline.render(listOf(one)).toByteArray().size
            return one.copy(task = one.task + "x".repeat(room))
        }
        SafetyBaseline.save(root, listOf(padded(SafetyBaseline.MAX_BYTES)))
        assertEquals(SafetyBaseline.MAX_BYTES.toLong(), root.findChild(SafetyBaseline.FILE_NAME)!!.length)
        assertEquals(1, SafetyBaseline.read(root)!!.size)
        try {
            SafetyBaseline.save(root, listOf(padded(SafetyBaseline.MAX_BYTES + 1)))
            fail("saved a baseline that can't be read back")
        } catch (expected: java.io.IOException) {
            assertEquals("the one there stays", SafetyBaseline.MAX_BYTES.toLong(), root.findChild(SafetyBaseline.FILE_NAME)!!.length)
        }
    }

    // ---------- a baseline being edited ----------

    private val edited = "{\"version\":1,\"findings\":[{\"path\":\"a.yml\",\"check\":\"RISKY_OCTAL\",\"module\":\"file\",\"task\":\"t\"}]}"

    private fun diskProject(): Pair<Path, VirtualFile> {
        val disk = Files.createDirectories(out.resolve("project"))
        val diskRoot = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(disk)!!
        ReportExport.projectRoot = { diskRoot }
        return disk.resolve(SafetyBaseline.FILE_NAME) to diskRoot
    }

    private fun edit(folder: VirtualFile, text: String) {
        val document = FileDocumentManager.getInstance().getDocument(folder.findChild(SafetyBaseline.FILE_NAME)!!)!!
        WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
    }

    private fun discardEdits(folder: VirtualFile) {
        val file = folder.findChild(SafetyBaseline.FILE_NAME) ?: return
        FileDocumentManager.getInstance().getCachedDocument(file)?.let { FileDocumentManager.getInstance().reloadFromDisk(it) }
    }

    fun `test an edit of the baseline not saved to disk yet is the one used`() {
        val (file, folder) = diskProject()
        perform(SaveSafetyBaselineAction())
        try {
            edit(folder, edited)
            assertFalse("precondition, not on disk yet", "RISKY_OCTAL" in file.readText())
            assertTrue("1 accepted finding is no longer in the project" in exportMarkdown())
            assertFalse("reading it saves nothing", "RISKY_OCTAL" in file.readText())
            edit(folder, "{")
            notes.clear()
            perform(ExportMarkdownSafetyReportAction())
            assertEquals("an edit left halfway is reported, not skipped", NotificationType.ERROR, notes.single().second)
        } finally {
            discardEdits(folder)
        }
    }

    fun `test the same in a project folder that isn't on disk`() {
        myFixture.addFileToProject(SafetyBaseline.FILE_NAME, "{\"version\":1,\"findings\":[]}")
        try {
            edit(root, edited)
            assertTrue("1 accepted finding is no longer in the project" in exportMarkdown())
        } finally {
            discardEdits(root)
        }
    }

    fun `test with no edit pending a baseline changed on disk is the one used, also when it is open`() {
        val (file, folder) = diskProject()
        perform(SaveSafetyBaselineAction())
        assertNotNull("precondition, the IDE holds it", FileDocumentManager.getInstance().getDocument(folder.findChild(SafetyBaseline.FILE_NAME)!!))
        file.writeText(edited)
        assertTrue("1 accepted finding is no longer in the project" in exportMarkdown())
    }

    fun `test saving the baseline replaces an edit not saved to disk yet`() {
        val (file, folder) = diskProject()
        perform(SaveSafetyBaselineAction())
        try {
            edit(folder, edited)
            assertEquals("Ansible safety baseline saved to .gaphunter-ansible-baseline.json: no findings to accept.", note(SaveSafetyBaselineAction()))
            assertEquals(SafetyBaseline.render(emptyList()), file.readText())
            val document = FileDocumentManager.getInstance().getDocument(folder.findChild(SafetyBaseline.FILE_NAME)!!)!!
            assertEquals("the editor shows what was saved", SafetyBaseline.render(emptyList()), document.text)
            assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(document))
        } finally {
            discardEdits(folder)
        }
    }
}
