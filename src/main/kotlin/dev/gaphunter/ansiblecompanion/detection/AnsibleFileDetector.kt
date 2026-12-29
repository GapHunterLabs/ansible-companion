package dev.gaphunter.ansiblecompanion.detection

/**
 * Claims only files that are Ansible. Treating every .yml/.yaml file as
 * Ansible breaks Kubernetes, Helm, CloudFormation and Docker Compose
 * files, which share the extension.
 *
 * Pure, deliberately testable logic (no VirtualFile/PSI) so it can be
 * validated with plain JUnit without spinning up the platform. Wired to
 * the real platform via AnsibleFileTypeOverrider.
 *
 * The path counts inside a role (`roles/<role>/tasks/` and the other role
 * folders) and in a `playbooks` folder: right inside it, or in the folders
 * it holds next to its playbooks (`group_vars/`, `host_vars/`, `vars/`,
 * `tasks/`, `handlers/`, `inventory/`). A `playbooks` folder further up the
 * path doesn't claim what sits below it. `group_vars/` and `host_vars/` count
 * wherever they sit, since Ansible reads them next to any inventory or
 * playbook: a file right inside one, or in the one folder per group or host
 * it may hold (`group_vars/webservers/vault.yml`), and no deeper.
 *
 * Content is read as YAML structure, not as text: a word only counts as a
 * key of a top-level list item (a play or a task) or of an inventory group.
 * A group's `hosts:` counts only when every entry under it can be a host:
 * nothing, `~` or `null`, a mapping, an anchor or an alias. Ansible's YAML
 * inventory stops on a host whose value is text or a list, and that is how
 * a Docker Compose service, network or volume named `hosts` reads.
 * `hosts:`, `children:` or `vars:` count under `all:`. A file named like a
 * Compose file (`compose.yaml`, `docker-compose.yml` and their variants) is
 * never claimed as an inventory: a `hosts` service whose keys all hold
 * mappings is a valid inventory too, so only the name tells them apart. A
 * playbook or a role's task file with such a name is still claimed. A file with
 * `apiVersion:` and `kind:` at its root is a Kubernetes manifest and is
 * never claimed by its content. `extra_hosts:`, a Kubernetes `tls[].hosts`,
 * Helm's `ingress.hosts` list, a Taskfile's `tasks:` mapping, GitLab CI's
 * `when:` and a commented-out `# hosts:` are all left alone. Comments, blank
 * lines, document markers and a byte order mark don't use up the lines that
 * are read. Keys are read at the indentation each block uses (two spaces,
 * four or any other), and the text of a block scalar (`|`, `>`) is never
 * read as keys.
 */
object AnsibleFileDetector {

    private val ROLE_SUBDIRS = setOf("tasks", "handlers", "defaults", "vars", "meta", "library")

    /** Folders a playbooks folder holds next to its playbooks. */
    private val PLAYBOOK_SUBDIRS = setOf("group_vars", "host_vars", "vars", "tasks", "handlers", "inventory", "inventories")

    /** Of those, the ones that may hold one folder per group or host (`group_vars/webservers/vault.yml`). */
    private val PER_NAME_SUBDIRS = setOf("group_vars", "host_vars")

    /** Keys that only a play has. */
    private val PLAY_KEYS = setOf("hosts", "import_playbook", "ansible.builtin.import_playbook")

    /** Keys a task (or a block of tasks) has besides its module. Two of them make a task. */
    private val TASK_KEYS = setOf(
        "name", "when", "loop", "with_items", "register", "become", "notify", "tags", "block", "rescue", "always",
        "include_tasks", "import_tasks", "include_role", "import_role", "delegate_to", "changed_when", "failed_when",
        "until", "retries", "ignore_errors", "no_log", "args", "environment", "vars", "loop_control", "run_once",
    )

    /**
     * An inventory: any group (`webservers:`) holding `hosts:` with a mapping of hosts under it, or `all:` holding
     * hosts, child groups or vars. `children:` alone under another key is too common elsewhere (navigation trees) to
     * count.
     */
    private val ALL_GROUP_KEYS = setOf("hosts", "children", "vars")

    /** A fully qualified module name: namespace.collection.module. */
    private val FQCN = Regex("""[a-z0-9_]+\.[a-z0-9_]+\.[a-z0-9_]+""")

    private val KEY = Regex("""^([A-Za-z_][\w.\-]*)\s*:(\s|$)""")

    /** The header of a block scalar (`|`, `>-`, `|2`), whose text lines are never keys. */
    private val BLOCK_SCALAR = Regex("""^[|>][-+0-9]*\s*(#.*)?$""")

    /** A key of a block mapping as an inventory writes hosts: `web1:`, `10.0.0.5:`, `www[01:50].example.com:`. */
    private val HOST_ENTRY = Regex("""^[^\s\-\[{#][^#]*?:(\s|$)""")

    /** A host's value that leaves its host vars, if any, to the lines below: nothing, an anchor, a comment. */
    private val HOST_VALUE_BELOW = Regex("""^(?:&\S+)?\s*(?:#.*)?$""")

    /** A host's value on its own line, after an optional anchor: a null, a flow mapping or an alias. */
    private val HOST_VALUE_INLINE = Regex("""^(?:&\S+\s+)?(?:~|null|Null|NULL|\{.*|\*\S+)\s*(?:#.*)?$""")

    /**
     * The names Compose looks for (`compose.yaml`, `compose.yml`, `docker-compose.yaml`, `docker-compose.yml`) and the
     * variants written next to them (`compose.override.yaml`, `docker-compose.prod.yml`), compared in lower case.
     */
    private val COMPOSE_FILE_NAME = Regex("""(?:docker-)?compose(?:\.[\w-]+)*\.ya?ml""")

    /**
     * A byte order mark, which some editors write before the first line. The IDE drops it before the overrider and the
     * annotators pass a file's text here; this drops one too, for a caller that passes raw text.
     */
    private val BYTE_ORDER_MARK = Char(0xFEFF).toString()

    /** Lines of YAML read, not counting comments, blank lines and document markers. */
    private const val MAX_MEANINGFUL_LINES = 60

    fun looksLikeAnsible(path: String, content: CharSequence): Boolean {
        val normalized = normalize(path)
        if (!isYaml(normalized)) return false
        val composeFile = COMPOSE_FILE_NAME.matches(normalized.substringAfterLast('/').lowercase())
        return pathSignalsAnsible(normalized) || contentSignalsAnsible(content, composeFile)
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
        val folders = path.split('/').dropLast(1)
        return folders.indices.any { isRoleFolder(folders, it) || isPlaybooksFolder(folders, it) || isVarsFolder(folders, it) }
    }

    /** One of the folders a role keeps its files in (`tasks`, `defaults`, `meta` and the others). */
    fun isRoleFolderName(name: String): Boolean = name in ROLE_SUBDIRS

    /** The file sits in the `group_vars` or `host_vars` folder at [i], or in one folder below it. */
    private fun isVarsFolder(folders: List<String>, i: Int) =
        folders[i] in PER_NAME_SUBDIRS && folders.size - i - 1 <= 1

    /** `roles/<role>/tasks/` (or another role folder) starts at [i], at any depth below it. */
    private fun isRoleFolder(folders: List<String>, i: Int) =
        folders[i] == "roles" && i + 2 < folders.size && folders[i + 2] in ROLE_SUBDIRS

    /** The file sits right inside the `playbooks` folder at [i], or in a folder it holds next to its playbooks. */
    private fun isPlaybooksFolder(folders: List<String>, i: Int): Boolean {
        if (folders[i] != "playbooks") return false
        val below = folders.subList(i + 1, folders.size)
        return when (below.size) {
            0 -> true
            1 -> below[0] in PLAYBOOK_SUBDIRS
            2 -> below[0] in PER_NAME_SUBDIRS
            else -> false
        }
    }

    private fun contentSignalsAnsible(content: CharSequence, composeFile: Boolean): Boolean {
        var itemKeys = mutableListOf<String>()
        var topLevelKey: String? = null
        var read = 0
        var rootIsMapping: Boolean? = null
        var inventory = false
        // A group's `hosts:` being read: its indentation and its entries', how many entries were hosts, and whether the
        // last one left its value to the lines below it.
        var hostsIndent: Int? = null
        var hostEntryIndent: Int? = null
        var hostEntries = 0
        var hostValueBelow = false
        var rootHasApiVersion = false
        var rootHasKind = false
        // The indentation of the keys right under the current top-level line: YAML lets each block choose its own.
        var childIndent: Int? = null
        // The current top-level line opened a block scalar, whose text holds no keys.
        var inBlockScalar = false

        fun itemIsAnsible(keys: List<String>): Boolean =
            keys.any { it in PLAY_KEYS } || keys.any { FQCN.matches(it) } || keys.count { it in TASK_KEYS } >= 2

        /** Closes the `hosts:` being read; [allHosts] says no entry was something a host can't be. */
        fun endHosts(allHosts: Boolean) {
            if (allHosts && hostEntries > 0) inventory = true
            hostsIndent = null
            hostEntryIndent = null
            hostEntries = 0
            hostValueBelow = false
        }

        for (raw in content.removePrefix(BYTE_ORDER_MARK).lineSequence()) {
            val line = raw.trimEnd('\r')
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed == "---" || trimmed == "...") continue
            if (++read > MAX_MEANINGFUL_LINES) break

            val indent = line.length - line.trimStart(' ').length
            val isItem = trimmed == "-" || trimmed.startsWith("- ")
            if (rootIsMapping == null) rootIsMapping = !isItem
            if (indent > 0 && inBlockScalar) continue
            val hostsAt = hostsIndent
            if (hostsAt != null) {
                // `hosts:` of a group holds a mapping of hosts; a list (Helm's ingress, Istio), a sibling key or an
                // entry holding text (a Compose service named hosts: `image: nginx`) doesn't.
                if (indent <= hostsAt) {
                    // The block ends here, and this line is read as usual below.
                    endHosts(allHosts = true)
                } else {
                    val entryAt = hostEntryIndent ?: indent.also { hostEntryIndent = it }
                    if (indent > entryAt) {
                        // The first line under an entry with no value of its own: host vars are a mapping, not a list.
                        if (hostValueBelow && isItem) endHosts(allHosts = false) else hostValueBelow = false
                    } else if (indent < entryAt || isItem) {
                        endHosts(allHosts = false)
                    } else {
                        hostValueBelow = false
                        // A line that isn't a key decides nothing.
                        val entry = HOST_ENTRY.find(trimmed)
                        if (entry != null) {
                            val value = trimmed.substring(entry.range.last + 1).trim()
                            if (HOST_VALUE_BELOW.matches(value)) {
                                hostEntries++
                                hostValueBelow = true
                            } else if (HOST_VALUE_INLINE.matches(value)) {
                                hostEntries++
                            } else {
                                endHosts(allHosts = false)
                            }
                        }
                    }
                    continue
                }
            }
            if (indent == 0 && isItem) {
                // A compact list under a key of a mapping (`jobs:` then `- name:`) isn't a list of plays or tasks.
                if (rootIsMapping == true) continue
                if (itemIsAnsible(itemKeys)) return true
                itemKeys = mutableListOf()
                topLevelKey = null
                val afterDash = trimmed.removePrefix("-")
                val first = afterDash.trimStart()
                // An item's keys line up with its first one, right after the dash and its spaces (`- name:`, `-   name:`).
                childIndent = if (first.isEmpty()) null else 1 + afterDash.length - first.length
                inBlockScalar = BLOCK_SCALAR.matches(first)
                KEY.find(first)?.let { itemKeys += it.groupValues[1] }
                continue
            }
            if (indent == 0) {
                if (itemIsAnsible(itemKeys)) return true
                itemKeys = mutableListOf()
                val match = KEY.find(trimmed)
                topLevelKey = match?.groupValues?.get(1)
                childIndent = null
                inBlockScalar = match != null && BLOCK_SCALAR.matches(trimmed.substring(match.range.last + 1).trim())
                if (topLevelKey == "apiVersion") rootHasApiVersion = true
                if (topLevelKey == "kind") rootHasKind = true
                continue
            }
            if (childIndent == null) childIndent = indent
            if (indent == childIndent) {
                val match = KEY.find(trimmed) ?: continue
                val key = match.groupValues[1]
                if (topLevelKey != null) {
                    if (topLevelKey == "all" && key in ALL_GROUP_KEYS) {
                        inventory = true
                    } else if (key == "hosts") {
                        val value = trimmed.substring(match.range.last + 1).trim()
                        if (value.isEmpty() || value.startsWith("#")) hostsIndent = indent
                    }
                }
                if (topLevelKey == null && rootIsMapping == false) itemKeys += key
            }
        }
        endHosts(allHosts = true)
        val kubernetesManifest = rootHasApiVersion && rootHasKind
        return (inventory && !kubernetesManifest && !composeFile) || itemIsAnsible(itemKeys)
    }
}
