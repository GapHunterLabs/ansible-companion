package dev.gaphunter.ansiblecompanion.completion

import com.intellij.openapi.diagnostic.Logger
import java.io.InputStream

/**
 * Static, bundled index of module names + short descriptions -> no
 * dependency on Node, a language server, or a real Ansible/Python
 * install to offer FQCN-aware completion. This replaces an
 * ansible-language-server (LSP4IJ) approach that was dropped: that server
 * refuses to run outside WSL on Windows and shells out to `ansible`,
 * `ansible-lint`, `ansible-config` for exactly this kind of data — none
 * of which work for this plugin's real users. This index is just data,
 * fetched once from each module's DOCUMENTATION docstring in the real
 * upstream GitHub repositories and bundled as a plugin resource, so it
 * works identically on every OS with zero runtime dependency.
 *
 * Covers three namespaces: `ansible.builtin` from `ansible/ansible` at the
 * tag v2.22.1 (`lib/ansible/modules`, the current stable release,
 * fetched 2026-12-29), and `community.general` and `ansible.posix` from
 * `ansible-collections/community.general` and
 * `ansible-collections/ansible.posix` (`main`, `plugins/modules`,
 * fetched 2026-08-16). A module kept in git as a link to another
 * (`systemd` to `systemd_service`) is an alias and gets that module's
 * description.
 *
 * A builtin module that ansible-core deprecates but still ships (a real
 * `deprecated:` block in its `DOCUMENTATION` docstring) stays in the
 * index, so a project on an older Ansible still gets it, and
 * `ansible_module_deprecations.json` holds its note (the release that
 * removes it and its replacement). The `community.general` and
 * `ansible.posix` sets left deprecated modules out when they were
 * fetched.
 */
data class AnsibleModule(
    val namespace: String,
    val shortName: String,
    val description: String,
    /** Why not to use it, for a module ansible-core deprecates; `null` otherwise. */
    val deprecation: String? = null,
) {
    val fqcn: String get() = "$namespace.$shortName"
}

object AnsibleModuleIndex {
    private const val RESOURCE_PATH = "/ansible_module_index.json"
    internal const val DEPRECATIONS_PATH = "/ansible_module_deprecations.json"

    val modules: List<AnsibleModule> by lazy {
        val stream = javaClass.getResourceAsStream(RESOURCE_PATH)
            ?: error("Bundled resource $RESOURCE_PATH is missing from the plugin jar")
        withDeprecations(parse(stream), readDeprecations { javaClass.getResourceAsStream(DEPRECATIONS_PATH) })
    }

    /**
     * The notes file, as fqcn to note. Completion must never break over it: a missing or broken file gives no notes
     * and a warning in the IDE log. That the file matches the index is checked by the generator and by a test.
     */
    internal fun readDeprecations(open: () -> InputStream?): Map<String, String> =
        try {
            open()?.use { parseJsonObject(it.bufferedReader(Charsets.UTF_8).readText()) }.orEmpty()
        } catch (e: Exception) {
            Logger.getInstance(AnsibleModuleIndex::class.java).warn("Ignoring $DEPRECATIONS_PATH: it can't be read", e)
            emptyMap()
        }

    /** Each module with its note, if it has one. A note for a module the index doesn't hold is left out. */
    internal fun withDeprecations(modules: List<AnsibleModule>, notes: Map<String, String>): List<AnsibleModule> =
        if (notes.isEmpty()) modules else modules.map { module -> notes[module.fqcn]?.let { module.copy(deprecation = it) } ?: module }

    /**
     * Exposed separately from [modules] so tests can feed a synthetic
     * JSON without touching the classpath. Each JSON key is the
     * module's full FQCN (`namespace.namespace.shortName`, e.g.
     * `ansible.builtin.copy` or `community.general.docker_container`)
     * -- split on the LAST dot, since collection namespaces themselves
     * contain a dot (`ansible.builtin`, `community.general`,
     * `ansible.posix`) and module short names never do.
     */
    private val SIMPLE_MARKUP = Regex("""\b[CIMBUOVEP]\(([^()]*)\)""")
    private val LINK_MARKUP = Regex("""\b[LR]\(([^,()]*),[^()]*\)""")

    /**
     * Ansible's documentation markup as plain text for the popup: `C(apt-repo)` -> `apt-repo`, `L(text,url)` -> `text`,
     * `U(url)` -> `url`. A malformed mark (`C(unclosed`) is left as it is.
     */
    fun plainText(description: String): String =
        SIMPLE_MARKUP.replace(LINK_MARKUP.replace(description) { it.groupValues[1].trim() }) { it.groupValues[1] }

    fun parse(stream: InputStream): List<AnsibleModule> {
        val text = stream.bufferedReader(Charsets.UTF_8).readText()
        return parseJsonObject(text)
            .map { (fqcn, description) ->
                val lastDot = fqcn.lastIndexOf('.')
                check(lastDot > 0) { "Expected a namespaced key (namespace.module), got '$fqcn'" }
                AnsibleModule(fqcn.substring(0, lastDot), fqcn.substring(lastDot + 1), plainText(description))
            }
            .sortedWith(compareBy({ it.namespace }, { it.shortName }))
    }

    /**
     * Hand-rolled minimal JSON object parser (flat string->string map only,
     * which is exactly the shape of ansible_builtin_modules.json) instead
     * of adding a JSON library dependency -> same "no new dependency for
     * a narrow, well-defined format" call as AnsibleVaultCipher/ArchiveExtractor.
     */
    private fun parseJsonObject(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var i = 0
        fun skipWhitespace() { while (i < text.length && text[i].isWhitespace()) i++ }
        fun parseString(): String {
            check(text[i] == '"')
            i++
            val sb = StringBuilder()
            while (text[i] != '"') {
                if (text[i] == '\\') {
                    i++
                    when (text[i]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'u' -> {
                            val code = text.substring(i + 1, i + 5).toInt(16)
                            sb.append(code.toChar())
                            i += 4
                        }
                        else -> sb.append(text[i])
                    }
                } else {
                    sb.append(text[i])
                }
                i++
            }
            i++ // closing quote
            return sb.toString()
        }

        skipWhitespace()
        check(text[i] == '{')
        i++
        skipWhitespace()
        if (text[i] == '}') return result
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            check(text[i] == ':')
            i++
            skipWhitespace()
            val value = parseString()
            result[key] = value
            skipWhitespace()
            when (text[i]) {
                ',' -> { i++; continue }
                '}' -> break
                else -> error("Unexpected character '${text[i]}' at offset $i")
            }
        }
        return result
    }
}
