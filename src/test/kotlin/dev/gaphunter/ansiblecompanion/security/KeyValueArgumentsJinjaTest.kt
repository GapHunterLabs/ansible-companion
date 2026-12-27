package dev.gaphunter.ansiblecompanion.security

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ansible's own splitter keeps a Jinja expression or statement together even when it holds spaces
 * (`login_password={{ item.pw }}`), so an unquoted value runs to the end of its last `{{ }}` or `{% %}`.
 */
class KeyValueArgumentsJinjaTest {

    @Test
    fun anExpressionWithSpacesStaysOneValue() {
        assertEquals(
            mapOf("query" to "x", "login_password" to "{{ item.pw }}", "db" to "app"),
            KeyValueArguments.parse("query=x login_password={{ item.pw }} db=app"),
        )
    }

    @Test
    fun expressionsInsideALongerValue() {
        assertEquals(mapOf("dest" to "/srv/{{ app name }}/{{ ver }}", "mode" to "0644"), KeyValueArguments.parse("dest=/srv/{{ app name }}/{{ ver }} mode=0644"))
        assertEquals(mapOf("v" to "{% if a %}b{% endif %}", "w" to "1"), KeyValueArguments.parse("v={% if a %}b{% endif %} w=1"))
        assertEquals("no spaces", mapOf("a" to "{{b}}", "c" to "d"), KeyValueArguments.parse("a={{b}} c=d"))
    }

    @Test
    fun anUnclosedExpressionEndsAtTheNextSpace() {
        assertEquals(mapOf("a" to "{{", "c" to "d"), KeyValueArguments.parse("a={{ b c=d"))
        assertEquals(mapOf("a" to "x{%"), KeyValueArguments.parse("a=x{% if"))
    }

    @Test
    fun aKeyInsideAnExpressionIsNotAnArgument() {
        assertEquals(mapOf("a" to "{{ f(x=1) }}"), KeyValueArguments.parse("a={{ f(x=1) }}"))
        assertEquals(mapOf("a" to "{{ d | default(b=2) }}", "c" to "3"), KeyValueArguments.parse("a={{ d | default(b=2) }} c=3"))
    }

    @Test
    fun quotedValuesAreUnchanged() {
        assertEquals(mapOf("a" to "{{ b }}", "c" to "d e"), KeyValueArguments.parse("a=\"{{ b }}\" c='d e'"))
    }
}
