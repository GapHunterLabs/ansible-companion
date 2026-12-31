package dev.gaphunter.ansiblecompanion.report

/** Small Ansible files whose findings are known, shared by the report tests. */
internal object ReportFixtures {
    /** A role task file (Ansible by its path): a password without no_log on line 2 and state: latest on line 6. */
    const val ROLE_TASKS = "- name: set the password\n" +
        "  ansible.builtin.user:\n" +
        "    name: app\n" +
        "    password: \"{{ vault_pw }}\"\n" +
        "- name: upgrade nginx\n" +
        "  ansible.builtin.apt:\n" +
        "    name: nginx\n" +
        "    state: latest\n"

    /** A playbook (Ansible by its content): get_url on line 4, column 7, with validate_certs off and no mode. */
    const val PLAYBOOK = "- hosts: web\n" +
        "  tasks:\n" +
        "    - name: fetch\n" +
        "      ansible.builtin.get_url:\n" +
        "        url: https://example.com/a\n" +
        "        dest: /tmp/a\n" +
        "        validate_certs: false\n"

    /** A role task file with nothing to report. */
    const val CLEAN_TASKS = "- name: install nginx\n" +
        "  ansible.builtin.apt:\n" +
        "    name: nginx\n" +
        "    state: present\n"

    /** YAML that isn't Ansible. */
    const val COMPOSE = "services:\n" +
        "  db:\n" +
        "    image: postgres\n" +
        "    environment:\n" +
        "      POSTGRES_PASSWORD: example\n"

    val ROLE_TASKS_FOUND = listOf(
        "roles/web/tasks/main.yml:2:3 NO_LOG_PASSWORD",
        "roles/web/tasks/main.yml:6:3 PACKAGE_LATEST",
    )
}
