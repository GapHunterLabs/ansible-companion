package dev.gaphunter.ansiblecompanion.completion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The ansible.builtin part of the index is taken from ansible-core 2.22.1 (`lib/ansible/modules` at the tag v2.22.1),
 * the current stable release, and the README says so.
 */
class AnsibleModuleIndexVersionTest {
    private val builtin = AnsibleModuleIndex.modules.filter { it.namespace == "ansible.builtin" }.associateBy { it.shortName }

    @Test
    fun `a module added in ansible-core 2_18 is offered`() {
        assertEquals("Retrieve mount information.", builtin["mount_facts"]?.description)
    }

    @Test
    fun `systemd, the name most playbooks use, is offered as the alias it is`() {
        val systemd = builtin["systemd"]
        val service = builtin["systemd_service"]
        assertTrue("systemd missing", systemd != null)
        assertTrue("systemd_service missing", service != null)
        assertEquals(service!!.description, systemd!!.description)
    }

    @Test
    fun `modules ansible-core 2_22 deprecates aren't offered`() {
        for (name in listOf("apt_key", "apt_repository")) assertFalse(name, name in builtin)
        assertTrue("the replacement it names is offered", "deb822_repository" in builtin)
    }

    @Test
    fun `descriptions are whole, not cut at the end of a line`() {
        assertEquals("Execute Ansible 'actions'", builtin["meta"]?.description)
        assertEquals("Replace all instances of a particular string in a file using a back-referenced regular expression", builtin["replace"]?.description)
        assertEquals("Try to connect to host, verify a usable python and return pong on success", builtin["ping"]?.description)
    }

    @Test
    fun `every builtin module has a description with no markup left`() {
        val markup = Regex("""\b[CIMBUOVEPLR]\(""")
        val bad = builtin.values.filter { it.description.isBlank() || markup.containsMatchIn(it.description) }
        assertEquals(emptyList<AnsibleModule>(), bad)
    }

    @Test
    fun `the README names the ansible-core release the module index comes from`() {
        assertTrue(File("README.md").readText().contains("ansible-core 2.22.1"))
    }
}
