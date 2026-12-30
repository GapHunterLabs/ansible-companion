package dev.gaphunter.ansiblecompanion.completion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The ansible.builtin part of the index is taken from ansible-core 2.22.1 (`lib/ansible/modules` at the tag v2.22.1),
 * the current stable release, and the README says so. A module it deprecates stays, with a note; the notes file is
 * checked against the index here, never while completing.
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
    fun `modules ansible-core 2_22 deprecates are still offered, with the release that removes them and their replacement`() {
        val note = "Deprecated: removed in ansible-core 2.25. Use ansible.builtin.deb822_repository."
        for (name in listOf("apt_key", "apt_repository")) assertEquals(name, note, builtin[name]?.deprecation)
        assertTrue("the replacement it names is offered", "deb822_repository" in builtin)
        assertEquals(null, builtin["deb822_repository"]?.deprecation)
    }

    @Test
    fun `only those two builtin modules carry a note`() {
        assertEquals(listOf("apt_key", "apt_repository"), builtin.values.filter { it.deprecation != null }.map { it.shortName }.sorted())
        assertTrue(AnsibleModuleIndex.modules.filter { it.namespace != "ansible.builtin" }.all { it.deprecation == null })
    }

    @Test
    fun `every note in the bundled notes file names a module of the bundled index`() {
        val notes = AnsibleModuleIndex.readDeprecations { javaClass.getResourceAsStream(AnsibleModuleIndex.DEPRECATIONS_PATH) }
        assertEquals(2, notes.size)
        val fqcns = AnsibleModuleIndex.modules.map { it.fqcn }.toSet()
        assertEquals(emptyList<String>(), notes.keys.filter { it !in fqcns })
    }

    private val two = listOf(AnsibleModule("ansible.builtin", "copy", "Copy files"), AnsibleModule("ansible.builtin", "apt_key", "Add a key"))

    @Test
    fun `a note for a module the index doesn't hold is left out`() {
        val result = AnsibleModuleIndex.withDeprecations(two, mapOf("ansible.builtin.gone" to "x", "ansible.builtin.apt_key" to "old"))
        assertEquals(listOf(null, "old"), result.map { it.deprecation })
        assertEquals(two.map { it.fqcn }, result.map { it.fqcn })
    }

    @Test
    fun `a notes file that is missing or broken gives no notes and no error`() {
        assertEquals(emptyMap<String, String>(), AnsibleModuleIndex.readDeprecations { null })
        for (broken in listOf("", "{", "not json", "{\"a.b.c\": }", "[1, 2]")) {
            val notes = runCatching { AnsibleModuleIndex.readDeprecations { broken.byteInputStream() } }
                .getOrElse { throw AssertionError("'$broken' threw: $it") }
            assertEquals("'$broken'", emptyMap<String, String>(), notes)
        }
        assertEquals(emptyMap<String, String>(), AnsibleModuleIndex.readDeprecations { throw java.io.IOException("unreadable") })
    }

    @Test
    fun `a well formed notes file is read`() {
        assertEquals(mapOf("a.b.c" to "gone"), AnsibleModuleIndex.readDeprecations { "{\"a.b.c\": \"gone\"}".byteInputStream() })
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
