package dev.gaphunter.ansiblecompanion.security

import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLQuotedText
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequence
import org.jetbrains.yaml.psi.YAMLSequenceItem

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
    /**
     * The variable that holds the loop item when the task itself loops (`loop:` or a `with_*` lookup): `item`, or the
     * name `loop_control.loop_var` gives it. Null when the task doesn't loop, and when `loop_var` isn't a plain name
     * (a template), which is not guessed.
     */
    val loopVariable: String? = null,
)

object AnsibleTaskExtractor {
    /** Modules whose free-form text is a command line, not `key=value` arguments. The quick fixes read it too. */
    internal val RAW_COMMAND_MODULES = setOf("command", "shell", "raw", "script", "win_command", "win_shell")

    /** Generous ceiling for how many block/rescue/always levels to walk up -- real playbooks never nest this deep. */
    private const val MAX_ANCESTOR_DEPTH = 20

    private data class ScalarArgument(val name: String, val text: String, val unquoted: Boolean)

    fun extract(sequenceItem: YAMLSequenceItem): AnsibleTask {
        val keyValues = sequenceItem.keysValues
        val keys = keyValues.map { it.keyText }
        val moduleName = AnsibleTaskKeywords.moduleKeyAmong(keys)
        val isGrouping = keys.any { it in AnsibleTaskKeywords.GROUPING_CONSTRUCTS }
        val hasNoLog = isTrueLiteral(keyValues.firstOrNull { it.keyText == "no_log" })
        val ignoresErrors = isTrueLiteral(keyValues.firstOrNull { it.keyText == "ignore_errors" })

        if (moduleName == null) {
            return AnsibleTask(null, emptyMap(), hasNoLog, isGrouping, ignoresErrors = ignoresErrors)
        }

        val moduleValue = keyValues.first { it.keyText == moduleName }.value
        val taskArgs = keyValues.firstOrNull { it.keyText == "args" }?.value as? YAMLMapping
        val freeForm = (moduleValue as? YAMLScalar)?.textValue
        val arguments = (scalarArguments(taskArgs) + keyValueArguments(moduleName, freeForm) + scalarArguments(moduleValue as? YAMLMapping))
            .associateBy { it.name }

        return AnsibleTask(
            moduleName = moduleName,
            parameters = arguments.mapValues { it.value.text },
            hasNoLog = hasNoLog,
            isGroupingConstruct = isGrouping,
            moduleFreeForm = freeForm,
            unquotedParameters = arguments.filterValues { it.unquoted }.keys,
            ignoresErrors = ignoresErrors,
            nonScalarParameters = nonScalarArgumentNames(taskArgs) + nonScalarArgumentNames(moduleValue as? YAMLMapping),
            loopVariable = loopVariable(keyValues),
        )
    }

    private val PLAIN_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

    private fun loopVariable(keyValues: Collection<YAMLKeyValue>): String? {
        if (keyValues.none { it.keyText == "loop" || it.keyText.startsWith("with_") }) return null
        val loopControl = keyValues.firstOrNull { it.keyText == "loop_control" }?.value as? YAMLMapping
        val renamed = loopControl?.getKeyValueByKey("loop_var") ?: return "item"
        val name = (renamed.value as? YAMLScalar)?.textValue?.trim() ?: return null
        return name.takeIf { PLAIN_NAME.matches(it) }
    }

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
     */
    fun resolveNoLogInherited(sequenceItem: YAMLSequenceItem): Boolean {
        var currentItem = sequenceItem
        var depth = 0
        while (depth < MAX_ANCESTOR_DEPTH) {
            val sequence = currentItem.parent as? YAMLSequence ?: return false
            val owningKeyValue = sequence.parent as? YAMLKeyValue ?: return false
            if (owningKeyValue.keyText !in AnsibleTaskKeywords.GROUPING_CONSTRUCTS) return false
            val outerMapping = owningKeyValue.parentMapping ?: return false
            if (isTrueLiteral(outerMapping.getKeyValueByKey("no_log"))) return true
            currentItem = outerMapping.parent as? YAMLSequenceItem ?: return false
            depth++
        }
        return false
    }

    private fun scalarArguments(mapping: YAMLMapping?): List<ScalarArgument> =
        mapping?.keyValues.orEmpty().mapNotNull { kv ->
            val scalar = kv.value as? YAMLScalar ?: return@mapNotNull null
            ScalarArgument(kv.keyText, scalar.textValue, scalar !is YAMLQuotedText)
        }

    /** `key=value` arguments of a free-form module value; always strings in Ansible, so never "unquoted". */
    private fun keyValueArguments(moduleName: String, freeForm: String?): List<ScalarArgument> {
        if (freeForm == null || moduleName.substringAfterLast('.') in RAW_COMMAND_MODULES) return emptyList()
        return KeyValueArguments.parse(freeForm).map { (name, value) -> ScalarArgument(name, value, unquoted = false) }
    }

    private fun nonScalarArgumentNames(mapping: YAMLMapping?): Set<String> =
        mapping?.keyValues.orEmpty()
            .filter { it.value is YAMLMapping || it.value is YAMLSequence }
            .map { it.keyText }
            .toSet()

    private fun scalarText(keyValue: YAMLKeyValue): String? = (keyValue.value as? YAMLScalar)?.textValue

    private fun isTrueLiteral(keyValue: YAMLKeyValue?): Boolean =
        AnsibleBoolean.parse(keyValue?.let { scalarText(it) }) == true
}
