package dev.gaphunter.ansiblecompanion.detection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where detection has to stop: Helm values and Istio resources that have a `hosts:` key, a `playbooks` folder high up in
 * an absolute path, and a byte order mark before the first line. Next to each, the Ansible shapes that must still be
 * claimed.
 */
class AnsibleDetectionBoundsTest {

    private fun claimed(path: String, content: String) = AnsibleFileDetector.looksLikeAnsible(path, content)

    private fun pathAlone(path: String) = AnsibleFileDetector.pathAloneSignalsAnsible(path)

    // `hosts:` under a top-level key

    @Test
    fun helmValuesWithIngressHostsAreNotAnsible() {
        // The ingress block of the values.yaml that `helm create` writes.
        val values = """
            replicaCount: 1
            image:
              repository: nginx
              pullPolicy: IfNotPresent
              tag: ""
            ingress:
              enabled: false
              className: ""
              annotations: {}
              hosts:
                - host: chart-example.local
                  paths:
                    - path: /
                      pathType: ImplementationSpecific
              tls: []
        """.trimIndent()
        assertFalse(claimed("charts/web/values.yaml", values))
    }

    @Test
    fun istioResourcesAreNotAnsible() {
        val virtualService = """
            apiVersion: networking.istio.io/v1
            kind: VirtualService
            metadata:
              name: reviews
            spec:
              hosts:
              - reviews
              http:
              - route:
                - destination:
                    host: reviews
                    subset: v1
        """.trimIndent()
        val serviceEntry = """
            apiVersion: networking.istio.io/v1
            kind: ServiceEntry
            metadata:
              name: external-api
            spec:
              hosts:
              - api.example.com
              ports:
              - number: 443
                name: https
                protocol: TLS
        """.trimIndent()
        assertFalse("VirtualService", claimed("istio/reviews.yaml", virtualService))
        assertFalse("ServiceEntry", claimed("istio/external.yaml", serviceEntry))
    }

    @Test
    fun aKubernetesManifestIsNotAnsibleEvenWithAMappingUnderHosts() {
        val manifest = "apiVersion: example.com/v1\nkind: Router\nspec:\n  hosts:\n    a.example.com:\n      port: 80\n"
        assertFalse(claimed("k8s/router.yaml", manifest))
    }

    @Test
    fun hostsWithAListOrNothingUnderItIsNotAnInventory() {
        assertFalse("a list", claimed("web.yml", "web:\n  hosts:\n    - a\n    - b\n"))
        assertFalse("a list at the same indentation", claimed("web.yml", "web:\n  hosts:\n  - a\n"))
        assertFalse("a flow list", claimed("web.yml", "web:\n  hosts: [a, b]\n"))
        assertFalse("a scalar", claimed("web.yml", "web:\n  hosts: a.example.com\n"))
        assertFalse("nothing, at the end", claimed("web.yml", "web:\n  hosts:\n"))
        assertFalse("nothing, then a sibling", claimed("web.yml", "web:\n  hosts:\n  port: 80\n"))
    }

    @Test
    fun inventoriesAreStillClaimed() {
        assertTrue("an IP address", claimed("hosts.yml", "webservers:\n  hosts:\n    10.0.0.5:\n"))
        assertTrue("a comment first", claimed("hosts.yml", "webservers:\n  hosts:\n    # the first\n    web1.example.com:\n"))
        assertTrue("a host range", claimed("hosts.yml", "webservers:\n  hosts:\n    www[01:50].example.com:\n"))
        assertTrue("host vars in a flow mapping", claimed("hosts.yml", "webservers:\n  hosts:\n    web1: {ansible_host: 10.0.0.5}\n"))
        assertTrue("a comment on the hosts line", claimed("hosts.yml", "webservers:\n  hosts: # prod\n    web1:\n"))
        assertTrue("all with hosts", claimed("inventory.yml", "all:\n  hosts:\n    web1:\n"))
    }

    // A `playbooks` folder in the path

    @Test
    fun aPlaybooksFolderHighUpInThePathDoesNotClaimEverythingBelowIt() {
        val deployment = "apiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: web\n"
        val workflow = "name: CI\non: push\njobs:\n  build:\n    runs-on: ubuntu-latest\n"
        assertFalse(pathAlone("C:/Users/dev/repos/playbooks/k8s/deployment.yaml"))
        assertFalse(claimed("C:/Users/dev/repos/playbooks/k8s/deployment.yaml", deployment))
        assertFalse(claimed("/home/dev/playbooks/.github/workflows/ci.yml", workflow))
        assertFalse(pathAlone("/home/playbooks/project/site.yml"))
        assertFalse(pathAlone("repo/playbooks/vars/extra/more.yml"))
        assertFalse("Windows separators", pathAlone("C:\\work\\playbooks\\k8s\\svc.yaml"))
    }

    @Test
    fun filesOfAPlaybooksFolderAreStillClaimedByTheirPath() {
        assertTrue(pathAlone("playbooks/site.yml"))
        assertTrue(pathAlone("/home/dev/repo/playbooks/site.yml"))
        assertTrue(pathAlone("repo/playbooks/group_vars/all.yml"))
        assertTrue(pathAlone("repo/playbooks/group_vars/webservers/vault.yml"))
        assertTrue(pathAlone("repo/playbooks/host_vars/web1.yml"))
        assertTrue(pathAlone("repo/playbooks/vars/main.yml"))
        assertTrue(pathAlone("repo/playbooks/tasks/setup.yml"))
        assertTrue(pathAlone("repo/playbooks/handlers/main.yml"))
        assertTrue(pathAlone("repo/playbooks/inventory/prod.yml"))
        assertTrue("the last playbooks folder counts", pathAlone("/srv/playbooks/x/playbooks/site.yml"))
        assertTrue("Windows separators", pathAlone("C:\\work\\playbooks\\site.yml"))
    }

    @Test
    fun aRolesFolderHigherUpInThePathDoesNotHideTheRole() {
        assertTrue(pathAlone("/home/dev/roles/archive/project/roles/web/tasks/main.yml"))
        assertTrue("Windows separators", pathAlone("C:\\roles\\old\\repo\\roles\\db\\handlers\\main.yml"))
        assertFalse("no role folder after either", pathAlone("/home/roles/x/project/roles/web/templates/app.yml"))
        assertFalse("the file itself is named like a role folder", pathAlone("roles/web/tasks.yml"))
    }

    // group_vars and host_vars, wherever the inventory sits

    @Test
    fun groupAndHostVarsAreClaimedAtAnyDepth() {
        assertTrue(pathAlone("group_vars/all.yml"))
        assertTrue(pathAlone("host_vars/web1.yaml"))
        assertTrue(pathAlone("/home/dev/repo/inventory/group_vars/webservers.yml"))
        assertTrue("one folder per group", pathAlone("repo/group_vars/webservers/vault.yml"))
        assertTrue("one folder per host", pathAlone("repo/inventories/prod/host_vars/web1/main.yml"))
        assertTrue("Windows separators", pathAlone("C:\\work\\inventory\\group_vars\\all.yml"))
    }

    @Test
    fun onlyTheFilesOfGroupAndHostVarsAreClaimed() {
        assertFalse("two folders below", pathAlone("repo/group_vars/web/extra/more.yml"))
        assertFalse("a file named like the folder", pathAlone("repo/group_vars.yml"))
        assertFalse("a longer folder name", pathAlone("repo/my_group_vars/all.yml"))
        assertFalse("another case", pathAlone("repo/Group_Vars/all.yml"))
        assertFalse("not yaml", pathAlone("repo/group_vars/README.md"))
        assertFalse("a folder holding group_vars further up", pathAlone("repo/group_vars/web/k8s/deploy/pod.yaml"))
    }

    // A byte order mark

    @Test
    fun aByteOrderMarkBeforeThePlayDoesNotHideIt() {
        val bom = Char(0xFEFF).toString()
        assertTrue(claimed("site.yml", bom + "- hosts: all\n  roles:\n    - web\n"))
        assertTrue("an inventory", claimed("hosts.yml", bom + "webservers:\n  hosts:\n    web1:\n"))
        assertFalse("other yaml", claimed("k8s/pod.yaml", bom + "apiVersion: v1\nkind: Pod\n"))
        assertFalse("nothing else", claimed("x.yml", bom))
    }
}
