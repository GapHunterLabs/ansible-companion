package dev.gaphunter.ansiblecompanion.security

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate
import org.jetbrains.yaml.psi.YAMLSequenceItem
import java.io.File

/**
 * Detection is free: the nine safety checks warn in the real editor with no license, with a license check that fails,
 * and with a license. What each fixture should show is read from the same pipeline the annotator uses, so this test
 * covers the license boundary and nothing else.
 */
class FreeSafetyChecksTest : BasePlatformTestCase() {
    private lateinit var savedLicense: () -> Boolean?

    override fun setUp() {
        super.setUp()
        savedLicense = ProGate.licenseCheck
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

    private val allNineKinds = setOf(
        "NO_LOG_PASSWORD", "NO_LOG_VAULT_INCLUDE", "VALIDATE_CERTS_DISABLED",
        "RISKY_FILE_PERMISSIONS", "RISKY_OCTAL", "RISKY_SHELL_PIPE",
        "PACKAGE_LATEST", "LATEST_VERSION", "AVOID_IMPLICIT_COPY_CONTENT",
    )

    private val fixtures = listOf("security_examples.yml", "safety_examples.yml")

    private class Result(val highlighted: List<String>, val expected: List<String>, val kinds: Set<String>)

    private fun run(name: String): Result {
        val demo = File("demo/roles/webserver/tasks/$name")
        assertTrue("fixture not found at ${demo.absolutePath}", demo.isFile)
        val file = myFixture.addFileToProject("roles/webserver/tasks/$name", demo.readText())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val highlighted = myFixture.doHighlighting(HighlightSeverity.WARNING)
            .filter { it.severity == HighlightSeverity.WARNING }
            .mapNotNull { it.description }
            .sorted()
        val findings = PsiTreeUtil.findChildrenOfType(myFixture.file, YAMLSequenceItem::class.java)
            .flatMap { AnsibleSecurityAnnotator().computeFindings(it)?.second.orEmpty() }
        return Result(highlighted, findings.map { it.message }.sorted(), findings.map { it.kind }.toSet())
    }

    private fun assertEveryCheckWarns(state: String) {
        val kinds = mutableSetOf<String>()
        for (name in fixtures) {
            val result = run(name)
            assertFalse("$name: the fixture has findings", result.expected.isEmpty())
            assertEquals("$name, $state", result.expected, result.highlighted)
            kinds += result.kinds
        }
        assertEquals("the fixtures cover the nine checks", allNineKinds, kinds)
    }

    fun `test without a license every check warns`() {
        ProGate.licenseCheck = { false }
        assertEveryCheckWarns("no license")
    }

    fun `test while the license service isn't ready every check warns`() {
        ProGate.licenseCheck = { null }
        assertEveryCheckWarns("license unknown")
    }

    fun `test a license check that throws leaves every check on`() {
        ProGate.licenseCheck = { throw IllegalStateException("facade broke") }
        assertEveryCheckWarns("license check failed")
    }

    fun `test with a license the checks are the same`() {
        ProGate.licenseCheck = { true }
        assertEveryCheckWarns("licensed")
    }
}
