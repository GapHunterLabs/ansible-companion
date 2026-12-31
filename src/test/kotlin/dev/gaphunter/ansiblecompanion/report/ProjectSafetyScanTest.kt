package dev.gaphunter.ansiblecompanion.report

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.detection.AnsiblePsiFiles
import dev.gaphunter.ansiblecompanion.report.ReportFixtures.CLEAN_TASKS
import dev.gaphunter.ansiblecompanion.report.ReportFixtures.COMPOSE
import dev.gaphunter.ansiblecompanion.report.ReportFixtures.PLAYBOOK
import dev.gaphunter.ansiblecompanion.report.ReportFixtures.ROLE_TASKS
import dev.gaphunter.ansiblecompanion.report.ReportFixtures.ROLE_TASKS_FOUND
import dev.gaphunter.ansiblecompanion.security.AnsibleSecurityAnnotator
import org.jetbrains.yaml.psi.YAMLSequenceItem
import java.io.File

/**
 * The project scan reports every safety finding of every Ansible file under a folder, where the editor shows it (the
 * module key of the task), with the editor's message. It leaves out what the editor doesn't check: YAML that isn't
 * Ansible, files that aren't YAML and excluded folders. A YAML file the IDE doesn't read as YAML is counted, not
 * checked, so the report can say so.
 */
class ProjectSafetyScanTest : BasePlatformTestCase() {
    private val root: VirtualFile get() = ModuleRootManager.getInstance(module).contentRoots.single()

    private fun scan(indicator: ProgressIndicator? = null) = ProjectSafetyScan.scan(project, root, "1.2.3", indicator)

    private fun brief(report: SafetyReport) = report.findings.map { "${it.path}:${it.line}:${it.column} ${it.kind}" }

    private fun add(path: String, text: String): PsiFile = myFixture.addFileToProject(path, text)

    private fun editorFindings(file: PsiFile) = AnsibleSecurityAnnotator().let { annotator ->
        PsiTreeUtil.findChildrenOfType(file, YAMLSequenceItem::class.java).flatMap { annotator.computeFindings(it)?.second.orEmpty() }
    }

    fun `test every finding of every Ansible file is reported where the editor shows it`() {
        add("roles/web/tasks/main.yml", ROLE_TASKS)
        val playbook = add("site.yml", PLAYBOOK)
        add("roles/web/tasks/clean.yml", CLEAN_TASKS)
        assertTrue("precondition, the playbook is Ansible by its content", AnsiblePsiFiles.isAnsible(playbook, playbook.virtualFile))

        val report = scan()

        assertEquals(
            ROLE_TASKS_FOUND + listOf("site.yml:4:7 VALIDATE_CERTS_DISABLED", "site.yml:4:7 RISKY_FILE_PERMISSIONS"),
            brief(report),
        )
        assertEquals("three Ansible files, one of them clean", 3, report.filesChecked)
        assertEquals("1.2.3", report.toolVersion)
        assertEquals(emptyList<String>(), report.filesNotReadAsYaml)
    }

    fun `test each finding carries the message the editor shows`() {
        val file = add("roles/web/tasks/main.yml", ROLE_TASKS)
        val messages = editorFindings(file).map { it.message }
        assertEquals("precondition, two findings in the editor", 2, messages.size)
        assertEquals(messages, scan().findings.map { it.message })
    }

    fun `test a YAML file that isn't Ansible and files that aren't YAML are left out`() {
        val compose = add("docker-compose.yml", COMPOSE)
        add("notes.txt", ROLE_TASKS)
        add("roles/web/tasks/README.md", ROLE_TASKS)
        assertFalse("precondition, compose is not Ansible", AnsiblePsiFiles.isAnsible(compose, compose.virtualFile))

        val report = scan()

        assertEquals(emptyList<String>(), brief(report))
        assertEquals("nothing here is Ansible", 0, report.filesChecked)
        assertEquals(emptyList<String>(), report.filesNotReadAsYaml)
    }

    fun `test both YAML extensions count, in any letter case`() {
        add("roles/web/tasks/a.yaml", ROLE_TASKS)
        add("roles/web/tasks/b.YML", ROLE_TASKS)
        assertEquals(
            listOf(
                "roles/web/tasks/a.yaml:2:3 NO_LOG_PASSWORD",
                "roles/web/tasks/a.yaml:6:3 PACKAGE_LATEST",
                "roles/web/tasks/b.YML:2:3 NO_LOG_PASSWORD",
                "roles/web/tasks/b.YML:6:3 PACKAGE_LATEST",
            ),
            brief(scan()),
        )
    }

    fun `test files under an excluded folder are left out`() {
        add("roles/web/tasks/main.yml", ROLE_TASKS)
        val build = add("build/roles/web/tasks/main.yml", ROLE_TASKS).virtualFile.parent.parent.parent.parent
        assertEquals("precondition", "build", build.name)
        PsiTestUtil.addExcludedRoot(module, build)
        try {
            val report = scan()
            assertEquals(ROLE_TASKS_FOUND, brief(report))
            assertEquals(1, report.filesChecked)
        } finally {
            PsiTestUtil.removeExcludedRoot(module, build)
        }
    }

    fun `test only the files under the given folder are reported, with paths relative to it`() {
        add("one/roles/web/tasks/main.yml", ROLE_TASKS)
        add("two/roles/web/tasks/main.yml", ROLE_TASKS)
        val one = root.findFileByRelativePath("one")!!
        val report = ProjectSafetyScan.scan(project, one, "1.2.3", null)
        assertEquals(ROLE_TASKS_FOUND, brief(report))
        assertEquals(1, report.filesChecked)
    }

    fun `test an empty project reports nothing`() {
        val report = scan()
        assertEquals(0, report.filesChecked)
        assertEquals(emptyList<ProjectFinding>(), report.findings)
        assertEquals(emptyList<String>(), report.filesNotReadAsYaml)
    }

    fun `test an empty file and a broken one are checked without an error`() {
        add("roles/web/tasks/empty.yml", "")
        add("roles/web/tasks/broken.yml", "- name: [unclosed\n  ansible.builtin.user:\n")
        assertEquals(2, scan().filesChecked)
    }

    // Over the IDE's size limit for code insight (2,500 KB by default) a file has no YAML PSI, so no check could run.
    fun `test a YAML file the IDE doesn't read as YAML is named, not checked`() {
        add("roles/web/tasks/huge.yml", ROLE_TASKS + "# filler\n".repeat(300_000))
        add("roles/web/tasks/main.yml", ROLE_TASKS)
        val report = scan()
        assertEquals(ROLE_TASKS_FOUND, brief(report))
        assertEquals(1, report.filesChecked)
        assertEquals(listOf("roles/web/tasks/huge.yml"), report.filesNotReadAsYaml)
    }

    fun `test a canceled scan stops instead of reporting part of the project`() {
        add("roles/web/tasks/main.yml", ROLE_TASKS)
        val canceled = EmptyProgressIndicator().apply { cancel() }
        try {
            scan(canceled)
            fail("a canceled scan returned a report")
        } catch (expected: ProcessCanceledException) {
            // what a canceled background task expects
        }
    }

    fun `test the demo project reports what the editor shows, with all nine checks in it`() {
        val demo = File("demo")
        val files = demo.walkTopDown().filter { it.isFile && (it.extension == "yml" || it.extension == "yaml") }.map {
            add(it.relativeTo(demo).invariantSeparatorsPath, it.readText().replace("\r\n", "\n"))
        }.toList()
        assertTrue("precondition, the demo has YAML files", files.size >= 5)
        val expected = files.filter { AnsiblePsiFiles.isAnsible(it, it.virtualFile) }.flatMap { file ->
            val path = file.virtualFile.path.removePrefix(root.path + "/")
            editorFindings(file).map { "$path ${it.kind}" }
        }.sorted()

        val report = scan()

        assertEquals(expected, report.findings.map { "${it.path} ${it.kind}" }.sorted())
        assertEquals(SafetyChecks.TITLES.keys, report.findings.map { it.kind }.toSet())
    }

    fun `test each finding carries its task's module and name, empty when the task has none`() {
        add("roles/web/tasks/main.yml", ROLE_TASKS)
        add("site.yml", PLAYBOOK)
        add(
            "roles/db/tasks/main.yml",
            "- ansible.builtin.apt:\n    name: postgresql\n    state: latest\n" +
                "- name: \"say \\\"hi\\\"\"\n  ansible.builtin.apt:\n    name: x\n    state: latest\n" +
                "- name:\n    - not a scalar\n  ansible.builtin.apt:\n    name: y\n    state: latest\n",
        )
        assertEquals(
            listOf(
                "roles/db/tasks/main.yml PACKAGE_LATEST ansible.builtin.apt|",
                "roles/db/tasks/main.yml PACKAGE_LATEST ansible.builtin.apt|say \"hi\"",
                "roles/db/tasks/main.yml PACKAGE_LATEST ansible.builtin.apt|",
                "roles/web/tasks/main.yml NO_LOG_PASSWORD ansible.builtin.user|set the password",
                "roles/web/tasks/main.yml PACKAGE_LATEST ansible.builtin.apt|upgrade nginx",
                "site.yml VALIDATE_CERTS_DISABLED ansible.builtin.get_url|fetch",
                "site.yml RISKY_FILE_PERMISSIONS ansible.builtin.get_url|fetch",
            ),
            scan().findings.map { "${it.path} ${it.kind} ${it.module}|${it.task}" },
        )
    }
}
