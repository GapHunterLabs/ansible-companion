package dev.gaphunter.ansiblecompanion.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The two readers every detector now shares: Ansible's boolean spellings and the old key=value argument style. */
class AnsibleBooleanAndKeyValueTest {

    @Test
    fun everySpellingAnsibleAccepts() {
        for (v in listOf("y", "yes", "on", "1", "true", "t", "YES", "True", " on ", "1.0")) assertEquals(v, true, AnsibleBoolean.parse(v))
        for (v in listOf("n", "no", "off", "0", "false", "f", "NO", "False", " off ", "0.0")) assertEquals(v, false, AnsibleBoolean.parse(v))
    }

    @Test
    fun whatCantBeDecidedIsNull() {
        for (v in listOf(null, "", " ", "{{ verify }}", "maybe", "2", "yess", "tru")) assertNull(v.toString(), AnsibleBoolean.parse(v))
    }

    @Test
    fun keyValueTokens() {
        assertEquals(
            mapOf("repo" to "https://example.com/a.git", "dest" to "/srv/app", "version" to "HEAD"),
            KeyValueArguments.parse("repo=https://example.com/a.git dest=/srv/app version=HEAD"),
        )
    }

    @Test
    fun quotedValuesKeepTheirSpacesAndLoseTheirQuotes() {
        assertEquals(
            mapOf("msg" to "a b", "name" to "x y", "q" to "say \"hi\""),
            KeyValueArguments.parse("msg='a b' name=\"x y\" q=\"say \\\"hi\\\"\""),
        )
    }

    @Test
    fun tokensThatArentKeyValueAreSkipped() {
        assertEquals(mapOf("dest" to "/srv"), KeyValueArguments.parse("secrets.yml dest=/srv =oops 9x=1"))
        assertEquals(emptyMap<String, String>(), KeyValueArguments.parse(""))
        assertEquals(mapOf("empty" to ""), KeyValueArguments.parse("empty="))
        assertEquals("an = inside the value", mapOf("url" to "http://x/?a=b&c=d"), KeyValueArguments.parse("url=http://x/?a=b&c=d"))
    }

    @Test
    fun aWordThatMerelyContainsEqualsInsideAnotherWordIsNotAKey() {
        assertEquals(emptyMap<String, String>(), KeyValueArguments.parse("--opt=1"))
    }
}
