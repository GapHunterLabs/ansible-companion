package dev.gaphunter.ansiblecompanion.security

import dev.gaphunter.ansiblecompanion.detection.YamlScalarText
import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLQuotedText
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequence
import org.jetbrains.yaml.psi.YAMLSequenceItem
import org.jetbrains.yaml.psi.YAMLValue

/**
 * Everything the pure detectors need about a single task, already
 * extracted from PSI. Detectors never see a [YAMLSequenceItem]/
 * [YAMLMapping] directly -- this is the ONLY file in this package that
 * touches YAML PSI, so a future PSI-shape bug (the kind that already bit
 * this plugin twice, see `KNOWN_ISSUES.md` Rounds 1/3) is contained to
 * one place, not scattered across every detector.
 *
 * `parameters` only ever holds simple scalar values (`key: value`) --
 * a module argument that's itself a nested map/list is omitted, not
 * stringified. A detector that needs to see a real value here should
 * fail closed (treat it as absent) rather than guess at a
 * representation of complex YAML. It merges the task-level `args:`
 * mapping in too, since that's how real Ansible supplies module
 * arguments; an argument written inline on the module wins on conflict.
 *
 * [moduleFreeForm] is the module's value when written as a single
 * scalar (`shell: cat x | grep y`, `include_vars: secrets.yml`) rather
 * than a parameter map -- Ansible's "free-form" argument style. Null
 * when the module value is a mapping or absent.
 *
 * [unquotedParameters] names the `parameters` entries written as plain,
 * unquoted YAML scalars. Quoting changes how YAML types a value --
 * `mode: 755` is the integer 755, `mode: '755'` is a string -- and
 * [YAMLScalar.getTextValue] alone hides that distinction.
 *
 * Aliases and merge keys are read the way Ansible's YAML loader reads them ([YamlSharedValues]): an alias stands for
 * its anchor's value, and a merge key brings in the keys the mapping doesn't write itself. The module is only ever one
 * the task writes itself. [readInFull] is false when an alias or a merge in the task, its module value or its `args:`
 * couldn't be read: a detector that warns because something is missing (a mode, no_log) says nothing then.
 *
 * Of a key written twice in one mapping, the last one counts, as it does for Ansible.
 */
data class AnsibleTask(
    val moduleName: String?,
    val parameters: Map<String, String>,
    val hasNoLog: Boolean,
    val isGroupingConstruct: Boolean,
    val moduleFreeForm: String? = null,
    val unquotedParameters: Set<String> = emptySet(),
    val ignoresErrors: Boolean = false,
    /** Arguments whose value is a mapping or a sequence (`content: {a: b}`), which [parameters] deliberately leaves out. */
    val nonScalarParameters: Set<String> = emptySet(),
    /** The scalars of each argument written as a sequence (`name: [git, curl]`); [nonScalarParameters] names it too. */
    val listParameters: Map<String, List<String>> = emptyMap(),
    /**
     * The variable that holds the loop item when the task itself loops (`loop:` or a `with_*` lookup): `item`, or the
     * name `loop_control.loop_var` gives it. Null when the task doesn't loop, and when `loop_var` isn't a plain name
     * (a template), which is not guessed.
     */
    val loopVariable: String? = null,
    /** False when an alias or a merge key in the task couldn't be read in full, so an argument may be missing here. */
    val readInFull: Boolean = true,
    /** The task's `name`, also through an alias or a merge; empty when it has none, or one that isn't a scalar. */
    val name: String = "",
)

object AnsibleTaskExtractor {
    /** Modules whose free-form text is a command line, not `key=value` arguments. The quick fixes read it too. */
    internal val RAW_COMMAND_MODULES = setOf("command", "shell", "raw", "script", "win_command", "win_shell")

    /** Generous ceiling for how many block/rescue/always levels to walk up -- real playbooks never nest this deep. */
    private const val MAX_ANCESTOR_DEPTH = 20

    private data class ScalarArgument(val name: String, val text: String, val unquoted: Boolean)

    fun extract(sequenceItem: YAMLSequenceItem): AnsibleTask {
        val shared = YamlSharedValues()
        val written = (sequenceItem.value as? YAMLMapping)?.keyValues ?: sequenceItem.keysValues
        val keyValues = (sequenceItem.value as? YAMLMapping)?.let { shared.entries(it) } ?: written.toList()
        val moduleName = AnsibleTaskKeywords.moduleKeyAmong(written.map { it.keyText })
        val isGrouping = written.any { it.keyText in AnsibleTaskKeywords.GROUPING_CONSTRUCTS }
        val hasNoLog = isTrueLiteral(shared, keyValues.lastOrNull { it.keyText == "no_log" })
        val ignoresErrors = isTrueLiteral(shared, keyValues.lastOrNull { it.keyText == "ignore_errors" })

        if (moduleName == null) {
            return AnsibleTask(null, emptyMap(), hasNoLog, isGrouping, ignoresErrors = ignoresErrors, readInFull = shared.complete)
        }

        val moduleValue = shared.resolve(written.last { it.keyText == moduleName }.value)
        val moduleArguments = shared.entriesOrNull(moduleValue)
        val taskArgs = shared.entriesOrNull(shared.resolve(keyValues.lastOrNull { it.keyText == "args" }?.value))
        val freeForm = (moduleValue as? YAMLScalar)?.let(YamlScalarText::valueOf)
        val arguments = (scalarArguments(shared, taskArgs) + keyValueArguments(moduleName, freeForm) + scalarArguments(shared, moduleArguments))
            .associateBy { it.name }
        val loopVariable = loopVariable(shared, keyValues)
        val lists = listArguments(shared, taskArgs) + listArguments(shared, moduleArguments)
        val readInFull = shared.complete
        // Read last: a name that can't be read takes nothing from what the checks know of the task.
        val name = shared.text(keyValues.lastOrNull { it.keyText == "name" }?.value)

        return AnsibleTask(
            moduleName = moduleName,
            parameters = arguments.mapValues { it.value.text },
            hasNoLog = hasNoLog,
            isGroupingConstruct = isGrouping,
            moduleFreeForm = freeForm,
            unquotedParameters = arguments.filterValues { it.unquoted }.keys,
            ignoresErrors = ignoresErrors,
            nonScalarParameters = nonScalarArgumentNames(shared, taskArgs) + nonScalarArgumentNames(shared, moduleArguments),
            listParameters = lists,
            loopVariable = loopVariable,
            readInFull = readInFull,
            name = name.orEmpty(),
        )
    }

    private val PLAIN_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

    private fun loopVariable(shared: YamlSharedValues, keyValues: Collection<YAMLKeyValue>): String? {
        if (keyValues.none { it.keyText == "loop" || it.keyText.startsWith("with_") }) return null
        val loopControl = shared.entriesOrNull(shared.resolve(keyValues.lastOrNull { it.keyText == "loop_control" }?.value))
        val renamed = loopControl?.lastOrNull { it.keyText == "loop_var" } ?: return "item"
        val name = shared.text(renamed.value)?.trim() ?: return null
        return name.takeIf { PLAIN_NAME.matches(it) }
    }

    /** The entries of [value] when it is a mapping, read through its merge keys; null when it isn't one. */
    private fun YamlSharedValues.entriesOrNull(value: YAMLValue?): List<YAMLKeyValue>? =
        (value as? YAMLMapping)?.let { entries(it) }

    /** The text of [value], or of what its alias stands for, when it is a scalar; null when it isn't one. */
    private fun YamlSharedValues.text(value: YAMLValue?): String? = (resolve(value) as? YAMLScalar)?.let(YamlScalarText::valueOf)

    /**
     * True if [sequenceItem] sits (directly or via nested block/rescue/
     * always) inside an outer task whose own `no_log: true` covers it.
     * Only walks block/rescue/always ancestors within the SAME file --
     * play-level/role-level `no_log` inheritance is a deliberate v1
     * limitation (would require cross-file/cross-scope resolution, the
     * exact kind of runtime context this feature avoids by design).
     *
     * PSI shape for the case this resolves
     * (`block:\n  - <task>\nno_log: true`): [sequenceItem]'s parent is
     * the [YAMLSequence] under `block:`; that sequence's parent is the
     * `block:` [YAMLKeyValue] itself; that key-value's enclosing
     * mapping is the OUTER task mapping, where `no_log` is a sibling
     * key of `block`, not a descendant of it.
     *
     * The outer task's `no_log` may come through a merge key (`<<: *quiet`). When that merge can't be read in full,
     * this answers true: a check that warns because no_log is missing says nothing rather than guess.
     */
    fun resolveNoLogInherited(sequenceItem: YAMLSequenceItem): Boolean {
        var currentItem = sequenceItem
        var depth = 0
        while (depth < MAX_ANCESTOR_DEPTH) {
            val sequence = currentItem.parent as? YAMLSequence ?: return false
            val owningKeyValue = sequence.parent as? YAMLKeyValue ?: return false
            if (owningKeyValue.keyText !in AnsibleTaskKeywords.GROUPING_CONSTRUCTS) return false
            val outerMapping = owningKeyValue.parentMapping ?: return false
            val shared = YamlSharedValues()
            val noLog = shared.entries(outerMapping).lastOrNull { it.keyText == "no_log" }
            if (isTrueLiteral(shared, noLog) || !shared.complete) return true
            currentItem = outerMapping.parent as? YAMLSequenceItem ?: return false
            depth++
        }
        return false
    }

    private fun scalarArguments(shared: YamlSharedValues, keyValues: List<YAMLKeyValue>?): List<ScalarArgument> =
        keyValues.orEmpty().mapNotNull { kv ->
            val scalar = shared.resolve(kv.value) as? YAMLScalar ?: return@mapNotNull null
            ScalarArgument(kv.keyText, YamlScalarText.valueOf(scalar), scalar !is YAMLQuotedText)
        }

    /** `key=value` arguments of a free-form module value; always strings in Ansible, so never "unquoted". */
    private fun keyValueArguments(moduleName: String, freeForm: String?): List<ScalarArgument> {
        if (freeForm == null || moduleName.substringAfterLast('.') in RAW_COMMAND_MODULES) return emptyList()
        return KeyValueArguments.parse(freeForm).map { (name, value) -> ScalarArgument(name, value, unquoted = false) }
    }

    private fun nonScalarArgumentNames(shared: YamlSharedValues, keyValues: List<YAMLKeyValue>?): Set<String> =
        keyValues.orEmpty()
            .filter { kv -> shared.resolve(kv.value).let { it is YAMLMapping || it is YAMLSequence } }
            .map { it.keyText }
            .toSet()

    private fun listArguments(shared: YamlSharedValues, keyValues: List<YAMLKeyValue>?): Map<String, List<String>> =
        keyValues.orEmpty().mapNotNull { kv ->
            val items = (shared.resolve(kv.value) as? YAMLSequence)?.items ?: return@mapNotNull null
            kv.keyText to items.mapNotNull { shared.text(it.value) }
        }.toMap()

    private fun isTrueLiteral(shared: YamlSharedValues, keyValue: YAMLKeyValue?): Boolean =
        AnsibleBoolean.parse(shared.text(keyValue?.value)) == true
}
