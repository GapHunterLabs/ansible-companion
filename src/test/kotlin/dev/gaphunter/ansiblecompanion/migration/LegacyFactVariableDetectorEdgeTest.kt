package dev.gaphunter.ansiblecompanion.migration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fact variables as real playbooks write them: per-interface facts, nested access, escapes, long conditions. */
class LegacyFactVariableDetectorEdgeTest {
    private fun names(text: String, bare: Boolean = false) = LegacyFactVariableDetector.find(text, bare).map { it.variable }

    /**
     * Gathered facts include one variable per network interface (`ansible_eth0`, `ansible_ens192`, `ansible_lo`), among
     * the most used facts in real playbooks. They move under ansible_facts in 2.24 like the others.
     */
    @Test
    fun perInterfaceFactsAreFound() {
        assertEquals(listOf("ansible_eth0"), names("{{ ansible_eth0.ipv4.address }}"))
        assertEquals(listOf("ansible_ens192"), names("{{ ansible_ens192['ipv4']['address'] }}"))
    }

    @Test
    fun nestedAccessKeepsTheRestOfTheExpression() {
        val text = "{{ ansible_env.HOME }}/{{ ansible_default_ipv4['address'] }}"
        val hits = LegacyFactVariableDetector.find(text, false)
        assertEquals(listOf("ansible_env", "ansible_default_ipv4"), hits.map { it.variable })
        assertEquals(listOf("ansible_facts.env", "ansible_facts.default_ipv4"), hits.map { it.replacement })
        for (h in hits) assertEquals(h.variable, text.substring(h.start, h.end))
    }

    /** Inside a double-quoted YAML value, `\"` is an escaped quote of the YAML string, not the start of a Jinja string. */
    @Test
    fun escapedYamlQuotesDontHideAFact() {
        assertEquals(listOf("ansible_hostname"), names("{{ \\\"a\\\" ~ ansible_hostname }}"))
    }

    @Test
    fun aBareConditionWithBracesAndFiltersIsRead() {
        assertEquals(listOf("ansible_os_family"), names("{{ ansible_os_family == 'Debian' }}", bare = true))
        assertEquals(listOf("ansible_distribution_major_version"),
            names("ansible_distribution_major_version | int >= 8 and 'x' not in ansible_facts.packages", bare = true))
    }

    @Test
    fun oddInputIsSafe() {
        for (text in listOf("", "ansible_", "{{ ansible_", "{{ ansible_os_family", "}} ansible_os_family {{", "{{ 'ansible_os_family }}")) {
            LegacyFactVariableDetector.find(text, false)
            LegacyFactVariableDetector.find(text, true)
        }
        assertTrue(names("{{ ansible_os_family", bare = false).isEmpty())
    }

    @Test
    fun aLongConditionStaysFast() {
        val text = (1..2_000).joinToString(" and ") { "ansible_os_family != 'x$it'" }
        val started = System.nanoTime()
        assertEquals(2_000, names(text, bare = true).size)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $ms ms", ms < 1_000)
    }

    @Test
    fun theUsualInterfaceNamesAreFacts() {
        for (name in listOf("ansible_lo", "ansible_docker0", "ansible_enp0s3", "ansible_wlp2s0", "ansible_bond0", "ansible_br0",
            "ansible_br_lan", "ansible_eth0_100", "ansible_virbr0", "ansible_vethab12cd")) {
            assertEquals(name, listOf(name), names("{{ $name.ipv4.address }}"))
        }
    }

    /** Connection variables and lookalikes without the interface number stay user variables. */
    @Test
    fun wordsThatOnlyLookLikeAnInterfaceAreNot() {
        for (name in listOf("ansible_user", "ansible_host", "ansible_port", "ansible_ethernet", "ansible_ens", "ansible_br",
            "ansible_lookup", "ansible_tap", "ansible_uplink", "ansible_loop_var")) {
            assertEquals(name, emptyList<String>(), names("{{ $name }}"))
        }
    }

    @Test
    fun aFactInsideAnEscapedYamlStringIsText() {
        assertEquals(emptyList<String>(), names("{{ \\\"ansible_hostname\\\" }}"))
        assertEquals("after the string closes, scanning goes on", listOf("ansible_os_family"),
            names("{{ \\\"ansible_hostname\\\" ~ ansible_os_family }}"))
        assertEquals("a single-quoted Jinja string inside", emptyList<String>(), names("{{ 'say \\\"ansible_hostname\\\"' }}"))
    }
}
