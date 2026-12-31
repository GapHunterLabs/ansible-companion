package dev.gaphunter.ansiblecompanion.completion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Jinja2 delimiters as they show up in real playbooks, next to YAML that uses the same braces: nested flow mappings,
 * whitespace control, raw blocks, braces inside strings, and long lines the editor scans on every keystroke.
 */
class JinjaExpressionDetectorEdgeTest {

    private fun scan(text: String) = JinjaExpressionDetector.scan(text)

    /** `{b: 1}}` ends a nested YAML flow mapping; it isn't a Jinja closer. */
    @Test
    fun aNestedYamlFlowMappingIsNotAStrayCloser() {
        for (text in listOf("{a: {b: 1}}", "data: {users: {alice: admin}}", "[{name: web, vars: {port: 80}}]")) {
            assertEquals(text, emptyList<JinjaSyntaxIssue>(), scan(text).issues)
            assertEquals(text, emptyList<JinjaRegion>(), scan(text).regions)
        }
    }

    @Test
    fun whitespaceControlIsOneStatement() {
        val r = scan("{%- if x -%}a{%- endif -%}")
        assertEquals(2, r.regions.size)
        assertTrue(r.regions.all { it.kind == JinjaRegion.Kind.STATEMENT })
        assertEquals(emptyList<JinjaSyntaxIssue>(), r.issues)
    }

    @Test
    fun anExpressionWithADictLiteralIsOneRegion() {
        val text = "{{ {'a': 1} | to_json }}"
        val r = scan(text)
        assertEquals(listOf(0..text.length - 1), r.regions.map { it.range })
        assertEquals(emptyList<JinjaSyntaxIssue>(), r.issues)
    }

    /** A closer inside a quoted string is still inside the expression: no warning on valid Jinja. */
    @Test
    fun aCloserInsideAQuotedStringIsNotTheEnd() {
        val text = "{{ value | default('}}') }}"
        val r = scan(text)
        assertEquals(emptyList<JinjaSyntaxIssue>(), r.issues)
        assertEquals(listOf(0..text.length - 1), r.regions.map { it.range })
    }

    @Test
    fun theEdgesOfTheText() {
        assertEquals(emptyList<JinjaRegion>(), scan("").regions)
        assertEquals(1, scan("{{").issues.size)
        assertEquals(1, scan("{%").issues.size)
        assertEquals(1, scan("}}").issues.size)
        assertEquals(listOf(0..3), scan("{{}}").regions.map { it.range })
        assertEquals("a lone brace is plain YAML", emptyList<JinjaSyntaxIssue>(), scan("{ } { }").issues)
    }

    @Test
    fun longLinesStayFast() {
        for (text in listOf("{{".repeat(20_000), "}}".repeat(20_000), "{{ x }}".repeat(5_000), "a{".repeat(20_000), "{{ " + "{".repeat(20_000) + "}".repeat(20_000))) {
            val started = System.nanoTime()
            scan(text)
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("took $ms ms on ${text.length} characters", ms < 500)
        }
    }

    /** Inside a comment, Jinja ignores every other delimiter. */
    @Test
    fun bracesInsideACommentAreJustText() {
        val r = scan("{# was {{ old and {% if x #} {{ new }}")
        assertEquals(listOf(JinjaRegion.Kind.COMMENT, JinjaRegion.Kind.EXPRESSION), r.regions.map { it.kind })
        assertEquals(emptyList<JinjaSyntaxIssue>(), r.issues)
    }

    /** `{% raw %}` exists to write literal braces: nothing inside it is a syntax error. */
    @Test
    fun aRawBlockIsNotScanned() {
        for (text in listOf("{% raw %}{{ not closed{% endraw %}", "{%- raw -%}}} {{{% endraw %}", "x: \"{% raw %}{{ .Values.port }}{% endraw %}\"")) {
            assertEquals(text, emptyList<JinjaSyntaxIssue>(), scan(text).issues)
        }
        assertEquals("after the raw block, scanning resumes", 1, scan("{% raw %}{{{% endraw %} {{ broken").issues.size)
    }

    @Test
    fun quotesInsideAnExpressionAtTheirEdges() {
        // Jinja's own escape inside a single-quoted string: {{ 'it\'s }}' ~ x }}
        assertEquals("escaped quote", emptyList<JinjaSyntaxIssue>(), scan("{{ 'it\\'s }}' ~ x }}").issues)
        // A YAML-escaped double quote, as written inside msg: "...": {{ \"a }}\" ~ x }}
        val yaml = scan("{{ \\\"a }}\\\" ~ x }}")
        assertEquals("a YAML-escaped double quote", emptyList<JinjaSyntaxIssue>(), yaml.issues)
        assertEquals(1, yaml.regions.size)
        val open = scan("{{ 'never closed }}")
        assertEquals("a quote left open swallows the closer", 1, open.issues.size)
        assertTrue(open.issues.single().message.contains("Unterminated"))
    }

    @Test
    fun aStrayCloserAfterAClosedFlowMappingIsStillReported() {
        assertEquals(1, scan("{a: 1} }}").issues.size)
        assertEquals(1, scan("plain }} text").issues.size)
    }

    /** The braces of a dictionary inside an expression end that dictionary, not the expression. */
    @Test
    fun aDictionaryInsideADictionaryIsPartOfTheExpression() {
        // Jinja2 3.1.6's lexer reads each of these as one region that covers all of it.
        for (text in listOf(
            "{{ base | combine({'a': {'b': 1}}) }}",
            "{{ {'a': {'b': {'c': 1}}} }}",
            "{{ {'a': {'b': 1}}}}",
            "{{ {'a': 1}}}",
            "{{ {}}}",
            "{{ {'a': '{'} }}",
            "{{ {'a': \"}\"} }}",
            "{% set x = {'a': {'b': 1}} %}",
            "{% set x = {'a': {'b': 1}}%}",
            "{{- {'a': {'b': 1}} -}}",
            "{{ base | combine({\n  'a': {\n    'b': 1}}) }}",
            // The same inside a double-quoted YAML value, where Jinja's quotes are written with a backslash.
            "{{ {\\\"a\\\": {\\\"}\\\": 1}} }}",
        )) {
            assertEquals(text, emptyList<JinjaSyntaxIssue>(), scan(text).issues)
            assertEquals(text, listOf(text.indices), scan(text).regions.map { it.range })
        }
    }

    @Test
    fun afterANestedDictionaryScanningGoesOn() {
        val two = scan("{{ {'a': {'b': 1}} }} and {{ {'c': {'d': 2}} }}")
        assertEquals(listOf(0..20, 26..46), two.regions.map { it.range })
        assertEquals(emptyList<JinjaSyntaxIssue>(), two.issues)
        val stray = scan("{{ {'a': {'b': 1}} }} }}")
        assertEquals("a closer too many is still reported, where it is", listOf(22), stray.issues.map { it.offset })
    }

    /** Jinja2 rejects these too: the first closer ends the dictionary, and nothing ends the expression. */
    @Test
    fun aDictionaryLeftOpenLeavesTheExpressionOpen() {
        for (text in listOf("{{ {'a': 1 }}", "{{ foo({ }}", "{{ {'a': {'b': 1} }}", "{% if {'a': 1 %}")) {
            val r = scan(text)
            assertEquals(text, listOf(0), r.issues.map { it.offset })
            assertTrue(text, r.issues.single().message.startsWith("Unterminated Jinja2"))
        }
        assertEquals("the braces of a comment count for nothing", emptyList<JinjaSyntaxIssue>(), scan("{# {'a': { #}").issues)
    }

    @Test
    fun anUnclosedRawBlockIsReported() {
        val r = scan("{% raw %}{{ x }}")
        assertEquals(1, r.issues.size)
        assertTrue(r.issues.single().message.contains("raw"))
    }
}
