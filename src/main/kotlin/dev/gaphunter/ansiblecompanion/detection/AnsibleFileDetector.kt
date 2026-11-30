package dev.gaphunter.ansiblecompanion.detection

/**
 * Addresses complaint #1 from out/evidence_7792.md: the leading free
 * plugin claims EVERY .yml/.yaml file as Ansible and breaks Kubernetes,
 * Helm, Cloudformation, and Docker-compose in the process.
 *
 * Pure, deliberately testable logic (no VirtualFile/PSI) so it can be
 * validated with plain JUnit without spinning up the platform. Wired to
 * the real platform via AnsibleFileTypeOverrider.
 *
 * Content is read as YAML structure, not as text: a word only counts as a
 * key of a top-level list item (a play or a task) or of the inventory's
 * `all:` group. `extra_hosts:`, a Kubernetes `tls[].hosts`, a Taskfile's
 * `tasks:` mapping, GitLab CI's `when:` and a commented-out `# hosts:` are
 * all left alone. Comments, blank lines and document markers don't use up
 * the lines that are read.
 */
object AnsibleFileDetector {

    private val ROLE_SUBDIRS = setOf("tasks", "handlers", "defaults", "vars", "meta", "library")

    /** Keys that only a play has. */
    private val PLAY_KEYS = setOf("hosts", "import_playbook", "ansible.builtin.import_playbook")

    /** Keys a task (or a block of tasks) has besides its module. Two of them make a task. */
    private val TASK_KEYS = setOf(
        "name", "when", "loop", "with_items", "register", "become", "notify", "tags", "block", "rescue", "always",
        "include_tasks", "import_tasks", "include_role", "import_role", "delegate_to", "changed_when", "failed_when",
        "until", "retries", "ignore_errors", "no_log", "args", "environment", "vars", "loop_control", "run_once",
    )

    /**
     * An inventory: any group (`webservers:`) holding `hosts:`, or `all:` holding hosts, child groups or vars.
     * `children:` alone under another key is too common elsewhere (navigation trees) to count.
     */
    private val ALL_GROUP_KEYS = setOf("hosts", "children", "vars")

    /** A fully qualified module name: namespace.collection.module. */
    private val FQCN = Regex("""[a-z0-9_]+\.[a-z0-9_]+\.[a-z0-9_]+""")

    private val KEY = Regex("""^([A-Za-z_][\w.\-]*)\s*:(\s|$)""")

    /** Lines of YAML read, not counting comments, blank lines and document markers. */
    private const val MAX_MEANINGFUL_LINES = 60

    fun looksLikeAnsible(path: String, content: String): Boolean {
        val normalized = normalize(path)
        if (!isYaml(normalized)) return false
        return pathSignalsAnsible(normalized) || contentSignalsAnsible(content)
    }

    /** I/O-free check, so the overrider can skip reading the file when the path alone is already enough. */
    fun pathAloneSignalsAnsible(path: String): Boolean {
        val normalized = normalize(path)
        if (!isYaml(normalized)) return false
        return pathSignalsAnsible(normalized)
    }

    private fun normalize(path: String) = path.replace('\\', '/')

    private fun isYaml(path: String): Boolean {
        val lower = path.lowercase()
        return lower.endsWith(".yml") || lower.endsWith(".yaml")
    }

    private fun pathSignalsAnsible(path: String): Boolean {
        val segments = path.split('/')
        if (segments.contains("playbooks")) return true

        val rolesIdx = segments.indexOf("roles")
        if (rolesIdx in 0..(segments.size - 3) && segments[rolesIdx + 2] in ROLE_SUBDIRS) return true

        return false
    }

    private fun contentSignalsAnsible(content: String): Boolean {
        var itemKeys = mutableListOf<String>()
        var topLevelKey: String? = null
        var read = 0
        var rootIsMapping: Boolean? = null

        fun itemIsAnsible(keys: List<String>): Boolean =
            keys.any { it in PLAY_KEYS } || keys.any { FQCN.matches(it) } || keys.count { it in TASK_KEYS } >= 2

        for (raw in content.lineSequence()) {
            val line = raw.trimEnd('\r')
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed == "---" || trimmed == "...") continue
            if (++read > MAX_MEANINGFUL_LINES) break

            val indent = line.length - line.trimStart(' ').length
            val isItem = trimmed == "-" || trimmed.startsWith("- ")
            if (rootIsMapping == null) rootIsMapping = !isItem
            if (indent == 0 && isItem) {
                // A compact list under a key of a mapping (`jobs:` then `- name:`) isn't a list of plays or tasks.
                if (rootIsMapping == true) continue
                if (itemIsAnsible(itemKeys)) return true
                itemKeys = mutableListOf()
                topLevelKey = null
                KEY.find(trimmed.removePrefix("-").trimStart())?.let { itemKeys += it.groupValues[1] }
                continue
            }
            if (indent == 0) {
                if (itemIsAnsible(itemKeys)) return true
                itemKeys = mutableListOf()
                topLevelKey = KEY.find(trimmed)?.groupValues?.get(1)
                continue
            }
            if (indent == 2) {
                val key = KEY.find(trimmed)?.groupValues?.get(1) ?: continue
                if (topLevelKey != null && (key == "hosts" || (topLevelKey == "all" && key in ALL_GROUP_KEYS))) return true
                if (topLevelKey == null && rootIsMapping == false) itemKeys += key
            }
        }
        return itemIsAnsible(itemKeys)
    }
}
