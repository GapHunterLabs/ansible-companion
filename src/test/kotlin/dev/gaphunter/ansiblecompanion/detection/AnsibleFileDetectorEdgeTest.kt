package dev.gaphunter.ansiblecompanion.detection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The plugin's first promise: claim Ansible files and leave every other YAML alone. These are real shapes of
 * Kubernetes, Compose, Taskfile, GitLab CI and GitHub Actions files that share words with Ansible.
 */
class AnsibleFileDetectorEdgeTest {

    private fun claimed(path: String, content: String) = AnsibleFileDetector.looksLikeAnsible(path, content)

    @Test
    fun aKubernetesIngressWithTlsHostsIsNotAnsible() {
        val ingress = """
            apiVersion: networking.k8s.io/v1
            kind: Ingress
            metadata:
              name: web
            spec:
              tls:
                - hosts:
                    - example.com
                  secretName: web-tls
        """.trimIndent()
        assertFalse(claimed("k8s/ingress.yaml", ingress))
    }

    @Test
    fun aComposeFileWithExtraHostsIsNotAnsible() {
        val compose = "services:\n  web:\n    image: nginx\n    extra_hosts:\n      - \"db:10.0.0.5\"\n"
        assertFalse(claimed("docker-compose.yml", compose))
    }

    @Test
    fun aTaskfileIsNotAnsible() {
        val taskfile = "version: '3'\ntasks:\n  build:\n    cmds:\n      - go build ./...\n"
        assertFalse(claimed("Taskfile.yml", taskfile))
    }

    @Test
    fun aGitlabCiFileIsNotAnsible() {
        val ci = "deploy:\n  stage: deploy\n  environment:\n    name: production\n  when: manual\n  script: ./deploy.sh\n"
        assertFalse(claimed(".gitlab-ci.yml", ci))
    }

    @Test
    fun aGithubActionsWorkflowIsNotAnsible() {
        val wf = "name: CI\non: push\njobs:\n  build:\n    runs-on: ubuntu-latest\n    steps:\n      - name: Test\n        run: make test\n"
        assertFalse(claimed(".github/workflows/ci.yml", wf))
    }

    @Test
    fun aWordInACommentIsNotASignal() {
        assertFalse(claimed("k8s/pod.yaml", "# hosts: all  (old Ansible inventory, kept for reference)\napiVersion: v1\nkind: Pod\n"))
    }

    @Test
    fun realAnsibleShapesOutsideTheUsualFolders() {
        assertTrue("playbook at the root", claimed("site.yml", "- hosts: webservers\n  become: true\n  roles:\n    - nginx\n"))
        assertTrue("a task list", claimed("deploy.yml", "- name: Install nginx\n  ansible.builtin.package:\n    name: nginx\n  when: ansible_os_family == 'Debian'\n"))
        assertTrue("an inventory", claimed("inventory.yml", "all:\n  hosts:\n    web1:\n      ansible_host: 10.0.0.5\n"))
    }

    @Test
    fun pathsAtTheirEdges() {
        assertTrue("Windows separators", AnsibleFileDetector.pathAloneSignalsAnsible("C:\\work\\roles\\web\\tasks\\main.yml"))
        assertTrue("deeper under tasks", AnsibleFileDetector.pathAloneSignalsAnsible("roles/web/tasks/install/debian.yml"))
        assertFalse("roles is the last folder", AnsibleFileDetector.pathAloneSignalsAnsible("roles/main.yml"))
        assertFalse("templates aren't tasks", AnsibleFileDetector.pathAloneSignalsAnsible("roles/web/templates/app.yml"))
        assertFalse("a folder that only contains the word", AnsibleFileDetector.pathAloneSignalsAnsible("myroles/web/tasks/main.yml"))
        assertTrue("upper-case extension", AnsibleFileDetector.pathAloneSignalsAnsible("playbooks/SITE.YML"))
        assertFalse("not yaml", AnsibleFileDetector.pathAloneSignalsAnsible("playbooks/notes.yml.txt"))
    }

    @Test
    fun emptyAndOddContent() {
        assertFalse(claimed("x.yml", ""))
        assertFalse(claimed("x.yml", "\u0000\u0001\u0002"))
        assertFalse(claimed("x.yml", "\n".repeat(10_000)))
    }

    /** A long licence or comment header doesn't hide the play below it (it's well inside the bytes read). */
    @Test
    fun aLongCommentHeaderDoesNotHideThePlay() {
        val header = (1..40).joinToString("\n") { "# line $it of the header" } + "\n\n\n\n"
        assertTrue(claimed("deploy.yml", header + "- hosts: all\n  roles:\n    - web\n"))
    }

    /** Concourse writes `jobs:` then a compact `- name:` list at the root's indentation: a mapping, not tasks. */
    @Test
    fun aCompactListUnderAMappingKeyIsNotATaskList() {
        val pipeline = "resources:\n- name: repo\n  type: git\njobs:\n- name: build\n  serial: true\n  plan:\n  - get: repo\n"
        assertFalse(claimed("ci/pipeline.yml", pipeline))
    }

    @Test
    fun aNavigationTreeWithChildrenIsNotAnInventory() {
        assertFalse(claimed("docs/nav.yml", "nav:\n  children:\n    - title: Home\n      url: /\n"))
    }

    @Test
    fun inventoriesInTheirUsualShapes() {
        assertTrue("a group with hosts", claimed("hosts.yml", "webservers:\n  hosts:\n    web1:\n      ansible_host: 10.0.0.5\n"))
        assertTrue("all with children", claimed("inventory.yaml", "all:\n  children:\n    web:\n      hosts:\n        web1:\n"))
        assertTrue("all with vars only", claimed("group.yml", "all:\n  vars:\n    ansible_user: deploy\n"))
    }

    @Test
    fun playsAndTasksInTheirUsualShapes() {
        assertTrue("name before hosts", claimed("site.yml", "- name: web tier\n  hosts: web\n  roles:\n    - nginx\n"))
        assertTrue("a module alone", claimed("fw.yml", "- community.general.ufw:\n    rule: allow\n    port: '22'\n"))
        assertTrue("document marker first", claimed("site.yml", "---\n# play\n- hosts: all\n"))
        assertTrue("CRLF", claimed("site.yml", "- name: a\r\n  hosts: all\r\n"))
        assertTrue("import_playbook", claimed("main.yml", "- ansible.builtin.import_playbook: web.yml\n"))
    }

    @Test
    fun aPlayInsideABlockOfTextIsNotAPlay() {
        assertFalse(claimed("docs/example.yml", "description: |\n  - hosts: all\n    tasks:\n      - name: x\n"))
    }

    @Test
    fun aSingleTaskWordIsNotEnough() {
        assertFalse(claimed("list.yml", "- name: alice\n  email: a@example.com\n"))
    }

    @Test
    fun hostsInAnAppConfigIsNotAnsible() {
        assertFalse("a compact list under a key", claimed("app.yml", "endpoints:\n- hosts: [a, b]\n  port: 80\n"))
        assertFalse("deeper in a config", claimed("elasticsearch.yml", "cluster:\n  name: prod\ndiscovery:\n  seed:\n    hosts:\n      - es1\n"))
    }
}
