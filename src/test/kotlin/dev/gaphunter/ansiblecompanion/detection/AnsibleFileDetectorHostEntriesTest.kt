package dev.gaphunter.ansiblecompanion.detection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a group's `hosts:` must hold to make a file an inventory: entries that can be hosts. Ansible's YAML inventory
 * stops on a host whose value is text or a list, so one such entry means the block is something else, such as a Docker
 * Compose service named `hosts`. Next to each, the inventory shapes that must still be claimed.
 */
class AnsibleFileDetectorHostEntriesTest {

    private fun claimed(path: String, content: String) = AnsibleFileDetector.looksLikeAnsible(path, content)

    /** A Compose service named `hosts` whose keys all hold mappings: valid Compose and a valid inventory at once. */
    private val composeOrInventory = "services:\n  hosts:\n    build:\n      context: .\n    environment:\n      LOG_LEVEL: info\n"

    @Test
    fun aComposeServiceNamedHostsIsNotAnInventory() {
        assertFalse("two spaces", claimed("stack.yml", "services:\n  hosts:\n    image: nginx\n    ports:\n      - \"80:80\"\n"))
        assertFalse("four spaces", claimed("stack.yml", "services:\n    hosts:\n        image: nginx\n"))
        assertFalse("after another service", claimed("stack.yml", "services:\n  web:\n    image: nginx\n  hosts:\n    image: alpine\n"))
        assertFalse("a network named hosts", claimed("stack.yml", "networks:\n  hosts:\n    driver: bridge\n"))
        assertFalse("a volume named hosts", claimed("stack.yml", "volumes:\n  hosts:\n    driver: local\n"))
    }

    @Test
    fun everyEntryUnderHostsMustBeAHost() {
        assertFalse("a list after a mapping", claimed("stack.yml", "services:\n  hosts:\n    build:\n      context: .\n    ports:\n      - \"80:80\"\n"))
        assertFalse("text after a mapping", claimed("stack.yml", "services:\n  hosts:\n    build:\n      context: .\n    restart: always\n"))
        assertFalse("text after an empty host", claimed("hosts.yml", "webservers:\n  hosts:\n    web1:\n    web2: oops\n"))
    }

    @Test
    fun hostsHoldingSettingsOrListsIsNotAnInventory() {
        assertFalse("settings", claimed("app.yml", "database:\n  hosts:\n    primary: db1.example.com\n    replica: db2.example.com\n"))
        assertFalse("a list under an entry", claimed("app.yml", "web:\n  hosts:\n    web1:\n      - a\n"))
        assertFalse("a flow list", claimed("app.yml", "cache:\n  hosts:\n    redis: [a, b]\n"))
        assertFalse("quoted text", claimed("app.yml", "proxy:\n  hosts:\n    \"a.example\": 'x'\n"))
    }

    @Test
    fun aFileNamedLikeAComposeFileIsNeverAnInventory() {
        val names = listOf(
            "compose.yaml", "compose.yml", "docker-compose.yaml", "docker-compose.yml", "compose.override.yaml",
            "docker-compose.prod.yml", "Docker-Compose.YML", "C:\\work\\app\\docker-compose.yml", "/srv/app/compose.yaml",
        )
        for (name in names) assertFalse(name, claimed(name, composeOrInventory))
        assertFalse("even with all", claimed("compose.yaml", "all:\n  hosts:\n    web1:\n"))
    }

    @Test
    fun theLineLimitBoundsTheHostsCheck() {
        // services: is line 1, hosts: line 2, build: line 3, its keys run up to the line before the text.
        fun textAt(line: Int) = "services:\n  hosts:\n    build:\n" + (4 until line).joinToString("") { "      k$it: v\n" } + "    image: nginx\n"
        assertFalse("below the limit", claimed("stack.yml", textAt(59)))
        assertFalse("on the last line read", claimed("stack.yml", textAt(60)))
        assertTrue("past the last line read", claimed("stack.yml", textAt(61)))
    }

    @Test
    fun inventoryHostValuesStillCount() {
        assertTrue("null", claimed("hosts.yml", "webservers:\n  hosts:\n    web1: null\n    web2: ~\n"))
        assertTrue("an anchor and an alias", claimed("hosts.yml", "webservers:\n  hosts:\n    web1: &web\n      ansible_port: 22\n    web2: *web\n"))
        assertTrue("an anchor on a flow mapping", claimed("hosts.yml", "webservers:\n  hosts:\n    web1: &web {ansible_port: 22}\n"))
        assertTrue("a comment after a host", claimed("hosts.yml", "webservers:\n  hosts:\n    web1:  # primary\n    web2:\n"))
        assertTrue("host vars holding a list", claimed("hosts.yml", "webservers:\n  hosts:\n    web1:\n      tags:\n        - a\n    web2:\n"))
        assertTrue("then a sibling vars", claimed("hosts.yml", "webservers:\n  hosts:\n    web1:\n  vars:\n    http_port: 80\n"))
        assertTrue("then another group", claimed("hosts.yml", "webservers:\n  hosts:\n    web1:\ndbservers:\n  hosts:\n    db1:\n"))
        val many = (1..40).joinToString("") { "    web$it.example.com:\n      ansible_host: 10.0.0.$it\n" }
        assertTrue("many hosts", claimed("hosts.yml", "webservers:\n  hosts:\n$many"))
    }

    /** The same text is a valid inventory, so under another name it is still read as one. */
    @Test
    fun theSameTextUnderAnotherNameIsStillAnInventory() {
        assertTrue("stack.yml", claimed("stack.yml", composeOrInventory))
        assertTrue("a name that only contains compose", claimed("my-compose.yml", composeOrInventory))
        assertTrue("composer", claimed("composer.yml", composeOrInventory))
        assertTrue("a folder named docker-compose", claimed("docker-compose/hosts.yml", composeOrInventory))
    }

    @Test
    fun aPlaybookOrTaskFileNamedComposeIsStillClaimed() {
        assertTrue("a playbook", claimed("compose.yml", "- hosts: all\n  tasks:\n    - name: Start\n      community.docker.docker_compose_v2:\n        project_src: /srv/app\n"))
        assertTrue("a role's task file", claimed("roles/docker/tasks/compose.yml", ""))
        assertTrue("a playbooks folder", claimed("playbooks/docker-compose.yml", ""))
    }
}
