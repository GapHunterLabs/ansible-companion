package dev.gaphunter.ansiblecompanion.navigation

import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * Role references as playbooks write them today: fully qualified include/import_role (what ansible-lint asks for), the
 * dict form of a roles: entry, quoting, roles in a collection, and names that try to leave the roles folder.
 */
class AnsibleRoleNavigationEdgeTest : BasePlatformTestCase() {

    private fun target(fileName: String, text: String): String? {
        val offset = text.indexOf("<caret>")
        require(offset >= 0)
        val content = text.replace("<caret>", "")
        val vf = myFixture.tempDirFixture.getFile(fileName)?.also { existing ->
            com.intellij.openapi.application.WriteAction.runAndWait<Throwable> {
                com.intellij.openapi.vfs.VfsUtil.saveText(existing, content)
            }
        } ?: myFixture.tempDirFixture.createFile(fileName, content)
        myFixture.configureFromExistingVirtualFile(vf)
        val file = myFixture.file
        val position = file.findElementAt(offset)!!
        val targets = AnsibleRoleGotoDeclarationHandler(isLicensed = { true })
            .getGotoDeclarationTargets(position, position.textOffset, myFixture.editor)
        val psi = targets?.singleOrNull() as? PsiFile ?: return null
        return psi.virtualFile.path.substringAfter("/src/")
    }

    private fun role(name: String, path: String = "roles/$name/tasks/main.yml") =
        myFixture.addFileToProject(path, "- name: install $name\n  ansible.builtin.debug:\n    msg: hi\n")

    fun `test fully qualified include_role and import_role`() {
        role("nginx")
        for (module in listOf("ansible.builtin.include_role", "ansible.builtin.import_role")) {
            assertEquals(module, "roles/nginx/tasks/main.yml",
                target("site.yml", "- hosts: web\n  tasks:\n    - name: use it\n      $module:\n        name: ngi<caret>nx\n"))
        }
    }

    fun `test the dict form of a roles entry`() {
        role("nginx")
        assertEquals("block mapping", "roles/nginx/tasks/main.yml",
            target("site.yml", "- hosts: web\n  roles:\n    - role: ngi<caret>nx\n      vars:\n        port: 80\n"))
        assertEquals("flow mapping", "roles/nginx/tasks/main.yml",
            target("site.yml", "- hosts: web\n  roles:\n    - { role: ngi<caret>nx, tags: web }\n"))
    }

    fun `test a quoted role name`() {
        role("nginx")
        assertEquals("roles/nginx/tasks/main.yml", target("site.yml", "- hosts: web\n  roles:\n    - \"ngi<caret>nx\"\n"))
        assertEquals("roles/nginx/tasks/main.yml", target("site.yml", "- hosts: web\n  roles:\n    - 'ngi<caret>nx'\n"))
    }

    fun `test a playbook in a subfolder finds the roles folder above it`() {
        role("nginx")
        assertEquals("roles/nginx/tasks/main.yml",
            target("environments/prod/site.yml", "- hosts: web\n  roles:\n    - ngi<caret>nx\n"))
    }

    fun `test the nearest roles folder wins`() {
        role("nginx")
        role("nginx", "environments/prod/roles/nginx/tasks/main.yml")
        assertEquals("environments/prod/roles/nginx/tasks/main.yml",
            target("environments/prod/site.yml", "- hosts: web\n  roles:\n    - ngi<caret>nx\n"))
    }

    /** A name is one folder under roles/: a path that climbs out of it never opens a file. */
    fun `test a role name can't climb out of the roles folder`() {
        myFixture.addFileToProject("secret/tasks/main.yml", "- name: not a role\n  ansible.builtin.debug:\n    msg: x\n")
        role("nginx")
        for (name in listOf("../sec<caret>ret", "nginx/../../sec<caret>ret", "/etc/pass<caret>wd", "C:\\\\Win<caret>dows")) {
            assertNull(name, target("site.yml", "- hosts: web\n  roles:\n    - $name\n"))
        }
    }

    fun `test names that can't be resolved locally`() {
        role("nginx")
        assertNull("jinja", target("site.yml", "- hosts: web\n  roles:\n    - \"{{ web_r<caret>ole }}\"\n"))
        assertNull("a role in a collection", target("site.yml", "- hosts: web\n  roles:\n    - acme.web.ngi<caret>nx\n"))
        myFixture.addFileToProject("roles/only_handlers/handlers/main.yml", "- name: h\n  ansible.builtin.debug:\n    msg: x\n")
        assertNull("a role with no tasks/main", target("site.yml", "- hosts: web\n  roles:\n    - only_hand<caret>lers\n"))
    }

    fun `test the legacy namespace and the name spelling of the dict form`() {
        role("nginx")
        assertEquals("roles/nginx/tasks/main.yml",
            target("site.yml", "- hosts: web\n  tasks:\n    - ansible.legacy.include_role:\n        name: ngi<caret>nx\n"))
        assertEquals("roles/nginx/tasks/main.yml", target("site.yml", "- hosts: web\n  roles:\n    - name: ngi<caret>nx\n"))
    }

    fun `test a name inside a role entry's vars is not a role`() {
        role("nginx")
        assertNull(target("site.yml", "- hosts: web\n  roles:\n    - role: web\n      vars:\n        name: ngi<caret>nx\n"))
        assertNull("a task's own name", target("site.yml", "- hosts: web\n  tasks:\n    - name: ngi<caret>nx\n      ansible.builtin.debug:\n        msg: x\n"))
    }

    fun `test a dict entry can't climb out either`() {
        myFixture.addFileToProject("secret/tasks/main.yml", "- name: not a role\n  ansible.builtin.debug:\n    msg: x\n")
        assertNull(target("site.yml", "- hosts: web\n  roles:\n    - role: ../sec<caret>ret\n"))
    }
}
