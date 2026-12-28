package dev.gaphunter.ansiblecompanion.security

/**
 * How Ansible reads a boolean option (`no_log`, `validate_certs`, `update_only`, `create`...): the same spellings its
 * own `boolean()` conversion accepts, case-insensitive. Anything else, a Jinja expression included, can't be decided
 * statically and gives `null`.
 */
object AnsibleBoolean {
    private val TRUE = setOf("y", "yes", "on", "1", "true", "t", "1.0")
    private val FALSE = setOf("n", "no", "off", "0", "false", "f", "0.0")

    fun parse(text: String?): Boolean? {
        val value = text?.trim()?.lowercase() ?: return null
        return when (value) {
            in TRUE -> true
            in FALSE -> false
            else -> null
        }
    }
}

/**
 * The old `key=value` argument style (`git: repo=x dest=/srv version=HEAD`), read the way Ansible's own parser splits
 * it: whitespace-separated `name=value` tokens, a value in single or double quotes may hold spaces, and a token that
 * isn't `name=value` is skipped. Values come back without their quotes. In Ansible these values are always strings.
 * Like Ansible's splitter, an unquoted value keeps a closed Jinja expression or statement together with its spaces
 * (`login_password={{ item.pw }}`); an unclosed one ends at the next space.
 */
object KeyValueArguments {
    private val TOKEN = Regex("""(?:^|\s)([A-Za-z_][A-Za-z0-9_]*)=("(?:[^"\\]|\\.)*"|'[^']*'|(?:\{\{.*?}}|\{%.*?%}|\S)*)""")

    /** One `name=value` token: [value] without its quotes, and [valueRange], where the value is written (quotes included). */
    data class Token(val name: String, val value: String, val valueRange: IntRange)

    /** Every token of [freeForm], in order. A name written twice gives two tokens. */
    fun tokens(freeForm: String): List<Token> =
        TOKEN.findAll(freeForm).map { match ->
            val written = match.groups[2] ?: error("the value group always takes part in a match")
            Token(match.groupValues[1], unquoted(written.value), written.range)
        }.toList()

    /** The arguments of [freeForm]; for a name written twice, the last one, as Ansible reads it. */
    fun parse(freeForm: String): Map<String, String> = tokens(freeForm).associate { it.name to it.value }

    private fun unquoted(raw: String): String = when {
        raw.length >= 2 && raw.startsWith('"') && raw.endsWith('"') -> raw.substring(1, raw.length - 1).replace("\\\"", "\"")
        raw.length >= 2 && raw.startsWith('\'') && raw.endsWith('\'') -> raw.substring(1, raw.length - 1)
        else -> raw
    }
}
