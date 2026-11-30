package dev.gaphunter.ansiblecompanion.completion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The bundled module index as the completion popup shows it, and the hand-written JSON parser at its edges. */
class AnsibleModuleIndexEdgeTest {

    private fun parse(json: String) = AnsibleModuleIndex.parse(ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)))

    @Test
    fun theBundledIndexIsCleanForThePopup() {
        val modules = AnsibleModuleIndex.modules
        assertEquals("unique names", modules.size, modules.map { it.fqcn }.toSet().size)
        assertEquals("sorted by namespace then name", modules.sortedWith(compareBy({ it.namespace }, { it.shortName })), modules)
        val markup = Regex("""\b[CIMLBUOVRE]\(""")
        for (m in modules) {
            assertTrue("${m.fqcn}: name", m.shortName.matches(Regex("[a-z0-9_]+")))
            assertEquals("${m.fqcn}: surrounding spaces", m.description.trim(), m.description)
            assertTrue("${m.fqcn}: one line", '\n' !in m.description && '\r' !in m.description)
            assertTrue("${m.fqcn}: Ansible doc markup shows raw in the popup: ${m.description}", !markup.containsMatchIn(m.description))
            assertTrue("${m.fqcn}: too long for the popup (${m.description.length})", m.description.length <= 160)
        }
    }

    @Test
    fun theIndexIsLoadedOnce() {
        assertSame(AnsibleModuleIndex.modules, AnsibleModuleIndex.modules)
    }

    @Test
    fun unicodeEscapesIncludingSurrogatePairs() {
        val m = parse("""{"ns.c.mod": "caf\u00e9 \ud83d\ude80 \/ \"q\""}""").single()
        assertEquals("café 🚀 / \"q\"", m.description)
    }

    @Test
    fun whitespaceAndNewlinesBetweenTokens() {
        assertEquals(2, parse("{\n  \"a.b.c\" : \"x\" ,\r\n  \"a.b.d\":\"y\"\n}\n").size)
    }

    /** A broken resource must fail at load with an exception, never hang the completion thread. */
    @Test
    fun malformedJsonFailsFastAndNeverHangs() {
        val pool = Executors.newSingleThreadExecutor()
        try {
            for (bad in listOf("", "   ", "[]", "{", "{\"a.b.c\"", "{\"a.b.c\": \"x\"", "{\"a.b.c\" \"x\"}", "{\"a.b.c\": \"x\",}",
                "{\"a.b.c\": \"\\u12\"}", "{\"nodot\": \"x\"}", "{\"a.b.c\": 1}")) {
                val future = pool.submit<Any?> { runCatching { parse(bad) }.exceptionOrNull() }
                val error = try {
                    future.get(2, TimeUnit.SECONDS)
                } catch (e: java.util.concurrent.TimeoutException) {
                    future.cancel(true)
                    fail("hung on: $bad")
                }
                assertTrue("accepted malformed JSON: $bad", error != null)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun docMarkupBecomesPlainText() {
        assertEquals("Manage APT repositories using apt-repo", AnsibleModuleIndex.plainText("Manage APT repositories using C(apt-repo)"))
        assertEquals("systemd's systemd-creds decrypt plugin", AnsibleModuleIndex.plainText("C(systemd)'s C(systemd-creds decrypt) plugin"))
        assertEquals("see the guide", AnsibleModuleIndex.plainText("see L(the guide, https://docs.example.com)"))
        assertEquals("via https://pushover.net", AnsibleModuleIndex.plainText("via U(https://pushover.net)"))
        assertEquals("Returns data from Ohai", AnsibleModuleIndex.plainText("Returns data from I(Ohai)"))
    }

    /** Words that only look like a mark, and a mark left open, stay as they are. */
    @Test
    fun textThatIsNotMarkupIsKept() {
        for (text in listOf("TCP/UDP(s) ports", "a C(unclosed mark", "ABC(x) is not one letter", "", "plain")) {
            assertEquals(text, text, AnsibleModuleIndex.plainText(text))
        }
    }
}
