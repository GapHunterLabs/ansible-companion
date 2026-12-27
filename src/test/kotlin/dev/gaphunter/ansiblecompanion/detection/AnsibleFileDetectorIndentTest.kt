package dev.gaphunter.ansiblecompanion.detection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Detection by content with any indentation step, not only two spaces: YAML lets each block choose its own, and
 * four spaces is common in inventories. The look-alikes stay out at every step.
 */
class AnsibleFileDetectorIndentTest {

    private fun claimed(content: String) = AnsibleFileDetector.looksLikeAnsible("C:/work/hosts.yml", content)

    @Test
    fun inventoriesIndentedWithFourSpaces() {
        assertTrue("all with hosts", claimed("all:\n    hosts:\n        web1:\n            ansible_host: 10.0.0.5\n"))
        assertTrue("all with children", claimed("all:\n    children:\n        web:\n            hosts:\n                web1:\n"))
        assertTrue("all with vars", claimed("all:\n    vars:\n        ansible_user: deploy\n"))
        assertTrue("a group with hosts", claimed("webservers:\n    hosts:\n        web1:\n            ansible_host: 10.0.0.5\n"))
    }

    @Test
    fun otherIndentationSteps() {
        assertTrue("three spaces", claimed("all:\n   hosts:\n      web1:\n"))
        assertTrue("eight spaces", claimed("webservers:\n        hosts:\n                web1:\n"))
        assertTrue("a second group after a first one", claimed("dbservers:\n    vars:\n        x: 1\nwebservers:\n    hosts:\n        web1:\n"))
    }

    @Test
    fun aTaskWrittenWithSpacesAfterTheDash() {
        assertTrue(claimed("-   name: Install nginx\n    ansible.builtin.package:\n        name: nginx\n"))
        assertTrue("a play", claimed("-   name: Web\n    hosts: web\n"))
    }

    @Test
    fun lookAlikesIndentedWithFourSpacesStayOut() {
        assertFalse("Helm ingress hosts", claimed("ingress:\n    hosts:\n        - host: chart.local\n          paths: [/]\n"))
        assertFalse("hosts holding a scalar", claimed("server:\n    hosts: example.com\n    port: 80\n"))
        assertFalse("a navigation tree", claimed("nav:\n    children:\n        - title: Home\n"))
        assertFalse("a Kubernetes manifest", claimed("apiVersion: v1\nkind: ConfigMap\nmetadata:\n    name: x\nall:\n    hosts:\n        web1:\n"))
        assertFalse("hosts deeper than a group's own keys", claimed("config:\n    proxy:\n        hosts:\n            a.example:\n"))
    }

    @Test
    fun theTextOfABlockScalarIsNotKeys() {
        assertFalse("four spaces", claimed("description: |\n    hosts:\n        web1:\n"))
        assertFalse("two spaces", claimed("description: |\n  hosts:\n    web1:\n"))
        assertFalse("folded, with a chomping indicator", claimed("notes: >-\n  all:\n    hosts:\n      web1:\n"))
        assertFalse("a list of texts", claimed("- |\n  hosts: all\n- |\n  name: x\n  when: y\n"))
        assertFalse("the first key of an item holds the text", claimed("- run: |\n    hosts: all\n    become: true\n"))
    }

    @Test
    fun aBlockScalarDoesNotHideWhatFollowsIt() {
        assertTrue("an inventory after a text", claimed("description: |\n    a note\nall:\n    hosts:\n        web1:\n"))
        assertTrue("a task after a text key", claimed("- name: t\n  shell: |\n    echo hi\n  when: x\n"))
    }
}
