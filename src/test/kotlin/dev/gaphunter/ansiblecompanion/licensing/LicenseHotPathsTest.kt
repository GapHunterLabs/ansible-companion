package dev.gaphunter.ansiblecompanion.licensing

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.migration.AnsibleLegacyFactVariableInspection
import dev.gaphunter.ansiblecompanion.navigation.AnsibleRoleGotoDeclarationHandler

/**
 * What runs often (completion, the migration check, role navigation) asks the license through the shared cache, at
 * most once a minute; navigation looks at the language and the element before it asks at all.
 */
class LicenseHotPathsTest : BasePlatformTestCase() {
    private lateinit var savedLicense: () -> Boolean?
    private lateinit var savedLegacy: () -> Boolean
    private lateinit var savedOnChange: () -> Unit
    private var calls = 0
    private var n = 0

    override fun setUp() {
        super.setUp()
        savedLicense = ProGate.licenseCheck
        savedLegacy = ProGate.legacyCheck
        savedOnChange = LicenseCache.onChange
        ProGate.licenseCheck = { calls++; true }
        ProGate.legacyCheck = { false }
        LicenseCache.onChange = {}
        LicenseCache.reset()
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = savedLicense
            ProGate.legacyCheck = savedLegacy
            LicenseCache.onChange = savedOnChange
            LicenseCache.reset()
        } finally {
            super.tearDown()
        }
    }

    private fun open(text: String, path: String = "roles/web${n++}/tasks/main.yml") {
        val file = myFixture.addFileToProject(path, text.replace("<caret>", ""))
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        if ("<caret>" in text) myFixture.editor.caretModel.moveToOffset(text.indexOf("<caret>"))
    }

    fun `test completion asks the license once a minute, not on each popup`() {
        repeat(3) {
            open("- name: x\n  ansible.builtin.co<caret>\n")
            myFixture.completeBasic()
        }
        assertEquals(1, calls)
    }

    fun `test the migration check asks the license once a minute, not on each pass`() {
        myFixture.enableInspections(AnsibleLegacyFactVariableInspection())
        repeat(3) {
            open("- name: x\n  ansible.builtin.debug:\n    msg: \"{{ ansible_hostname }}\"\n")
            myFixture.doHighlighting()
        }
        assertEquals(1, calls)
    }

    private fun roleProject(): com.intellij.psi.PsiElement {
        myFixture.addFileToProject("roles/nginx/tasks/main.yml", "- name: install\n  ansible.builtin.package:\n    name: nginx\n")
        val text = "- hosts: web\n  roles:\n    - <caret>nginx\n"
        val file = myFixture.configureByText("site.yml", text.replace("<caret>", ""))
        return file.findElementAt(text.indexOf("<caret>"))!!
    }

    fun `test role navigation asks the license once a minute`() {
        val position = roleProject()
        repeat(3) {
            val targets = AnsibleRoleGotoDeclarationHandler().getGotoDeclarationTargets(position, position.textOffset, myFixture.editor)
            assertEquals(1, targets?.size)
        }
        assertEquals(1, calls)
    }

    fun `test navigation outside YAML or off a role reference never asks the license`() {
        var asked = 0
        val handler = AnsibleRoleGotoDeclarationHandler(isLicensed = { asked++; true })
        val text = myFixture.configureByText("notes.txt", "roles: nginx\n")
        val plain = text.findElementAt(8)!!
        assertNull(handler.getGotoDeclarationTargets(plain, 8, myFixture.editor))
        val yaml = "- hosts: web\n  vars:\n    who: <caret>nginx\n"
        val file = myFixture.configureByText("site.yml", yaml.replace("<caret>", ""))
        val scalar = file.findElementAt(yaml.indexOf("<caret>"))!!
        assertNull(handler.getGotoDeclarationTargets(scalar, scalar.textOffset, myFixture.editor))
        assertEquals(0, asked)
    }

    fun `test a role reference still needs the license`() {
        val position = roleProject()
        var asked = 0
        assertNull(AnsibleRoleGotoDeclarationHandler(isLicensed = { asked++; false }).getGotoDeclarationTargets(position, position.textOffset, myFixture.editor))
        assertEquals(1, asked)
    }

    fun `test the restart reaches an open project without throwing`() {
        assertNotNull("no restart method found on DaemonCodeAnalyzer", LicenseCache.restartMethod)
        assertEquals("restart", LicenseCache.restartMethod!!.name)
        assertTrue(LicenseCache.restartMethod!!.declaringClass.isAssignableFrom(DaemonCodeAnalyzer.getInstance(project).javaClass))
        open("- name: x\n  ansible.builtin.ping:\n")
        LicenseCache.restartHighlighting()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    fun `test with no restart method nothing is scheduled and nothing throws`() {
        open("- name: x\n  ansible.builtin.ping:\n")
        LicenseCache.restartHighlighting(null)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    fun `test a restart that fails in a project doesn't reach the IDE`() {
        open("- name: x\n  ansible.builtin.ping:\n")
        // A method of another class: invoking it on the real analyzer throws.
        LicenseCache.restartHighlighting(LicenseCacheTest.OldRestart::class.java.getMethod("restart"))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    fun `test the restart picks the method that isn't deprecated on this platform`() {
        val method = LicenseCache.restartMethod!!
        assertFalse("$method is deprecated here", method.isAnnotationPresent(java.lang.Deprecated::class.java))
        val withReason = runCatching { DaemonCodeAnalyzer::class.java.getMethod("restart", Any::class.java) }.getOrNull()
        if (withReason != null) assertEquals(withReason, method)
    }
}
