package dev.gaphunter.ansiblecompanion.fixes

import dev.gaphunter.ansiblecompanion.licensing.LicenseCache
import dev.gaphunter.ansiblecompanion.licensing.ProGate

/**
 * The fixes are Pro. Without a license they stay in the menu marked "(Pro)", change nothing and open the license
 * dialog. An unknown license and a license check that throws count as no license.
 */
class SafetyQuickFixLicenseTest : SafetyFixTestBase() {

    private fun withLicense(check: () -> Boolean?) {
        ProGate.licenseCheck = check
        LicenseCache.reset()
    }

    private fun assertMarkedProAndAsks(why: String, menuText: String) {
        val before = testData("nolog_user.before.yml")
        open("nolog_user.yml", before)
        caretOn("ansible.builtin.user")
        assertEquals(why, listOf("Add no_log: true (Pro)", "$FIX_ALL (Pro)"), safetyFixes())
        launch(menuText)
        assertEquals("$why: the file is unchanged", before, text)
        assertEquals("$why: one license dialog", 1, upsellRequests.size)
        assertTrue(why, upsellRequests.single().contains("Ansible Companion Pro"))
    }

    fun `test without a license the fix is marked Pro and opens the license dialog`() {
        withLicense { false }
        assertMarkedProAndAsks("no license", "Add no_log: true (Pro)")
    }

    fun `test while the license service isn't ready the fix is marked Pro`() {
        withLicense { null }
        assertMarkedProAndAsks("license unknown", "Add no_log: true (Pro)")
    }

    fun `test a license check that throws marks the fix Pro`() {
        withLicense { throw IllegalStateException("facade broke") }
        assertMarkedProAndAsks("license check failed", "Add no_log: true (Pro)")
    }

    fun `test without a license fix all changes nothing and opens the license dialog`() {
        withLicense { false }
        assertMarkedProAndAsks("fix all, no license", "$FIX_ALL (Pro)")
    }

    fun `test with a license the fixes carry no Pro mark`() {
        open("nolog_user.yml", testData("nolog_user.before.yml"))
        caretOn("ansible.builtin.user")
        assertEquals(listOf("Add no_log: true", FIX_ALL), safetyFixes())
    }

    fun `test a fix run right after a purchase works, and the editor sees the license at once`() {
        var bought = false
        var calls = 0
        withLicense { calls++; bought }
        val before = testData("nolog_user.before.yml")
        open("nolog_user.yml", before)
        caretOn("ansible.builtin.user")
        assertFalse(LicenseCache.isLicensedNow())
        val fix = myFixture.availableIntentions.first { it.text == "Add no_log: true (Pro)" }
        bought = true
        myFixture.launchAction(fix)
        assertFalse("the fix changed the file", before == text)
        assertEquals(emptyList<String>(), upsellRequests)
        val asked = calls
        assertTrue("the menu loses its Pro mark without waiting a minute", LicenseCache.isLicensedNow())
        assertEquals("and without asking again", asked, calls)
    }

    fun `test the license is asked again when the fix runs, not only when the menu is built`() {
        val before = testData("nolog_user.before.yml")
        open("nolog_user.yml", before)
        caretOn("ansible.builtin.user")
        val fix = myFixture.availableIntentions.first { it.text == "Add no_log: true" }
        val fixAll = myFixture.availableIntentions.first { it.text == FIX_ALL }
        withLicense { false }
        myFixture.launchAction(fix)
        myFixture.launchAction(fixAll)
        assertEquals("a license that ended after the menu was built fixes nothing", before, text)
        assertEquals(2, upsellRequests.size)
    }
}
