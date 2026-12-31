package dev.gaphunter.ansiblecompanion.fixes

import com.intellij.psi.util.PsiTreeUtil
import dev.gaphunter.ansiblecompanion.detection.YamlScalarText
import dev.gaphunter.ansiblecompanion.security.AnsibleBoolean
import dev.gaphunter.ansiblecompanion.security.AnsibleTaskExtractor
import dev.gaphunter.ansiblecompanion.security.AnsibleTaskKeywords
import dev.gaphunter.ansiblecompanion.security.KeyValueArguments
import org.jetbrains.yaml.psi.YAMLBlockScalar
import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLQuotedText
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequenceItem

/** A fix for one safety finding: its menu text and the edits it makes. */
data class SafetyFix(val text: String, val edits: List<TextEdit>)

/**
 * The quick fix for a safety finding of one task, read from its PSI:
 * - a password or a vault include without `no_log`: `no_log: true`, added as the task's last key, or set on a literal
 *   false one;
 * - `validate_certs` false: `true`;
 * - a decimal `mode` that looks octal: the octal string it looks like, quoted (`755` becomes `"0755"`);
 * - `state: latest` on a package manager: `present`;
 * - a file or directory created without a mode: a choice of two modes ([fixesFor]), never applied by Fix all.
 *
 * None wherever the fix would have to guess: a templated or empty `no_log`, a task written as a flow mapping (there's
 * no line to add), a mode with an 8 or a 9, or a key=value module line that is quoted or spans lines. Nor for an update
 * of every package (`name: "*"`), where `state: present` asks for something else. The warning stays and nothing is
 * changed. The checks without a fix need a decision only the author can make: the commit to pin, the shell to run a
 * pipeline in, the text to write.
 *
 * What a fix doesn't mean to change stays: the anchor and the tag of the value it replaces, which other tasks may use
 * through an alias, and the trailing blank lines of a `|+` block it adds a line after.
 *
 * An argument is fixed where Ansible reads it, the way [AnsibleTaskExtractor] merges them: one written on the module
 * wins over a key=value one, which wins over `args:`; within one mapping the last duplicate wins. When that place
 * can't be edited, no other one is: changing a value Ansible doesn't read would leave the finding in place.
 */
object SafetyFixPlanner {
    private const val RISKY_FILE_PERMISSIONS = "RISKY_FILE_PERMISSIONS"

    /** The argument that names the packages, and its two aliases. */
    private val PACKAGE_NAME_ARGUMENTS = listOf("name", "pkg", "package")

    private val FILE_MODES = listOf("0644" to "everyone can read", "0600" to "owner only")
    private val DIRECTORY_MODES = listOf("0755" to "everyone can read and enter", "0700" to "owner only")

    /**
     * What the quick-fix menu offers for a finding. A file or directory created without a mode gets two modes to pick
     * from, shared or owner only: which one is right depends on what the file holds, so the author picks and Fix all
     * never does. Every other finding gets its [plan], if it has one.
     */
    fun fixesFor(item: YAMLSequenceItem, kind: String): List<SafetyFix> =
        if (kind == RISKY_FILE_PERMISSIONS) modeChoices(item) else listOfNotNull(plan(item, kind))

    /** The one fix Fix all applies for a finding; null when there is none, or when it is a choice for the author. */
    fun plan(item: YAMLSequenceItem, kind: String): SafetyFix? = when (kind) {
        "NO_LOG_PASSWORD", "NO_LOG_VAULT_INCLUDE" -> noLog(item)
        "VALIDATE_CERTS_DISABLED" -> replaceArgument(item, "validate_certs", "Set validate_certs: true") { written ->
            if (AnsibleBoolean.parse(written.value) == false) "true" else null
        }
        "RISKY_OCTAL" -> octalMode(item)
        "PACKAGE_LATEST" -> if (updatesEveryPackage(item)) null else replaceArgument(item, "state", "Use state: present") { written ->
            if (written.value.trim().lowercase() == "latest") "present" else null
        }
        else -> null
    }

    /**
     * Whether the task names every package rather than some: `*`, alone or among others, and `all` for Chocolatey. With
     * `state: latest` that updates what is installed; with `present`, apt and dnf look for a package to install and
     * Chocolatey's module fails.
     */
    private fun updatesEveryPackage(item: YAMLSequenceItem): Boolean {
        val task = AnsibleTaskExtractor.extract(item)
        val every = if (task.moduleName?.substringAfterLast('.') == "win_chocolatey") "all" else "*"
        return PACKAGE_NAME_ARGUMENTS.any { argument ->
            (task.listParameters[argument].orEmpty() + listOfNotNull(task.parameters[argument]))
                .any { names -> names.split(',').any { it.trim().equals(every, ignoreCase = true) } }
        }
    }

    private fun noLog(item: YAMLSequenceItem): SafetyFix? {
        val task = item.value as? YAMLMapping ?: return null
        // A flow mapping task: neither a key to set nor a line to add is guessed at.
        if (task.text.startsWith("{")) return null
        // Of two no_log keys Ansible reads the last one, so that is the one to set.
        val existing = item.keysValues.lastOrNull { it.keyText == "no_log" }
        if (existing != null) {
            val scalar = YamlScalarText.unwrap(existing.value) as? YAMLScalar ?: return null
            if (AnsibleBoolean.parse(YamlScalarText.valueOf(scalar)) != false) return null
            return SafetyFix("Set no_log: true", listOf(TextEdit(YamlScalarText.startOffset(scalar), scalar.textRange.endOffset, "true")))
        }
        val edit = newLastKey(task, "no_log: true") ?: return null
        return SafetyFix("Add no_log: true", listOf(edit))
    }

    /**
     * The mode choices for a file or directory created without one, added as the last argument of the module, or of
     * `args:` when the module line has no arguments. None when a `mode` key is already written in either place, even
     * an empty one (the check doesn't read it, and a second key would be a duplicate), when the place is a flow
     * mapping, and when the module has no arguments at all.
     */
    private fun modeChoices(item: YAMLSequenceItem): List<SafetyFix> {
        val keyValues = item.keysValues
        val module = AnsibleTaskKeywords.moduleKeyAmong(keyValues.map { it.keyText }) ?: return emptyList()
        val moduleValue = keyValues.last { it.keyText == module }.value
        val moduleArguments = moduleValue as? YAMLMapping
        val args = keyValues.lastOrNull { it.keyText == "args" }?.value as? YAMLMapping
        if (listOfNotNull(moduleArguments, args).any { mapping -> mapping.keyValues.any { it.keyText == "mode" } }) return emptyList()
        val target = moduleArguments ?: args?.takeIf { moduleValue == null } ?: return emptyList()
        val state = AnsibleTaskExtractor.extract(item).parameters["state"]?.trim()?.lowercase()
        val directory = module.substringAfterLast('.') == "file" && state == "directory"
        return (if (directory) DIRECTORY_MODES else FILE_MODES).mapNotNull { (mode, who) ->
            val edit = newLastKey(target, "mode: \"$mode\"") ?: return@mapNotNull null
            SafetyFix("Set mode: \"$mode\" ($who)", listOf(edit))
        }
    }

    /**
     * [line] added as the last key of block [mapping], at its keys' indentation, on a new line after the one its last
     * value ends on. Null for a flow mapping, or when the indentation or the end of that line can't be read.
     */
    private fun newLastKey(mapping: YAMLMapping, line: String): TextEdit? {
        if (mapping.text.startsWith("{")) return null
        val text = mapping.containingFile?.viewProvider?.contents ?: return null
        val keys = mapping.keyValues
        val first = keys.minByOrNull { it.textRange.startOffset } ?: return null
        val last = keys.maxByOrNull { it.textRange.endOffset } ?: return null
        val column = keyColumn(text, first.textRange.startOffset) ?: return null
        val at = lineEndAfter(text, last) ?: return null
        return TextEdit(at, at, "\n" + " ".repeat(column) + line)
    }

    private fun octalMode(item: YAMLSequenceItem): SafetyFix? {
        val written = argumentWhereAnsibleReadsIt(item, "mode") ?: return null
        val scalar = written.scalar ?: return null
        if (scalar is YAMLQuotedText) return null
        val digits = written.value.trim()
        if (digits.isEmpty() || digits.first() == '0' || !digits.all { it in '0'..'7' }) return null
        val octal = "\"0$digits\""
        return SafetyFix("Quote the mode as $octal", listOf(TextEdit(written.start, written.end, octal)))
    }

    private fun replaceArgument(item: YAMLSequenceItem, name: String, fixText: String, replacement: (Written) -> String?): SafetyFix? {
        val written = argumentWhereAnsibleReadsIt(item, name) ?: return null
        val newValue = replacement(written) ?: return null
        return SafetyFix(fixText, listOf(TextEdit(written.start, written.end, newValue)))
    }

    /**
     * Where an argument's value is written: its absolute range (quotes included, its anchor and its tag not), its text,
     * and its scalar if it is one.
     */
    private data class Written(val start: Int, val end: Int, val value: String, val scalar: YAMLScalar?)

    /**
     * The value of argument [name] Ansible reads for this task, if the fix can edit it there. Null when the argument is
     * absent, and when it is in a key=value module line the fix can't edit: then no lower place is tried either.
     */
    private fun argumentWhereAnsibleReadsIt(item: YAMLSequenceItem, name: String): Written? {
        val keyValues = item.keysValues
        val module = AnsibleTaskKeywords.moduleKeyAmong(keyValues.map { it.keyText }) ?: return null
        val moduleValue = YamlScalarText.unwrap(keyValues.last { it.keyText == module }.value)
        scalarArgument(moduleValue as? YAMLMapping, name)?.let { return it }
        if (moduleValue is YAMLScalar && module.substringAfterLast('.') !in AnsibleTaskExtractor.RAW_COMMAND_MODULES) {
            if (KeyValueArguments.parse(YamlScalarText.valueOf(moduleValue)).containsKey(name)) return freeFormArgument(moduleValue, name)
        }
        return scalarArgument(keyValues.lastOrNull { it.keyText == "args" }?.value as? YAMLMapping, name)
    }

    private fun scalarArgument(mapping: YAMLMapping?, name: String): Written? {
        val keyValue: YAMLKeyValue = mapping?.keyValues?.lastOrNull { it.keyText == name && YamlScalarText.unwrap(it.value) is YAMLScalar } ?: return null
        val scalar = YamlScalarText.unwrap(keyValue.value) as YAMLScalar
        return Written(YamlScalarText.startOffset(scalar), scalar.textRange.endOffset, YamlScalarText.valueOf(scalar), scalar)
    }

    /**
     * Only a plain one-line key=value module line is edited: there the written text is the value Ansible reads, so a
     * token's offsets in one are offsets in the other. A quoted line has escapes and a multi-line one is folded.
     */
    private fun freeFormArgument(scalar: YAMLScalar, name: String): Written? {
        if (scalar is YAMLQuotedText || scalar.isMultiline) return null
        val written = scalar.text
        if ('\n' in written || written != scalar.textValue) return null
        val token = KeyValueArguments.tokens(written).lastOrNull { it.name == name } ?: return null
        val base = scalar.textRange.startOffset
        return Written(base + token.valueRange.first, base + token.valueRange.last + 1, token.value, null)
    }

    /**
     * The column of a block mapping key that starts at [offset], when only spaces and sequence dashes come before it on
     * its line (`  - name:`). Anything else there (a tab, an anchor, a tag) and the indentation isn't guessed.
     */
    private fun keyColumn(text: CharSequence, offset: Int): Int? {
        val lineStart = lastNewlineBefore(text, offset) + 1
        for (i in lineStart until offset) if (text[i] != ' ' && text[i] != '-') return null
        return offset - lineStart
    }

    /**
     * Where to add a line after key [last]: the end of the line its value ends on, after any comment there. Null if
     * something other than a comment follows the value on that line.
     *
     * When the value ends in a block, the line goes where it changes none of the block's text. A block that keeps its
     * trailing blank lines (`|+`) gets it after them. One that ends the file with no line break would take the new
     * line's break as its own, unless it drops its last one (`|-`), so there is no place for it: null.
     */
    private fun lineEndAfter(text: CharSequence, last: YAMLKeyValue): Int? {
        var end = last.textRange.endOffset
        while (end > last.textRange.startOffset && text[end - 1].isWhitespace()) end--
        var lineEnd = end
        while (lineEnd < text.length && text[lineEnd] != '\n') lineEnd++
        val rest = text.subSequence(end, lineEnd).trim()
        if (rest.isNotEmpty() && rest[0] != '#') return null
        val header = blockHeaderAt(text, last, end - 1) ?: return lineEnd
        if ('-' !in header && lineEnd == text.length) return null
        if ('+' in header) {
            var next = nextNewline(text, lineEnd + 1)
            while (next != null && text.subSequence(lineEnd + 1, next).isBlank()) {
                lineEnd = next
                next = nextNewline(text, lineEnd + 1)
            }
        }
        return lineEnd
    }

    /** The `|` or `>`, with its indicators, of the block that holds [offset], when that block is in the value of [last]. */
    private fun blockHeaderAt(text: CharSequence, last: YAMLKeyValue, offset: Int): String? {
        val leaf = last.containingFile.findElementAt(offset) ?: return null
        val block = PsiTreeUtil.getParentOfType(leaf, YAMLBlockScalar::class.java, false) ?: return null
        if (!PsiTreeUtil.isAncestor(last, block, true)) return null
        return text.subSequence(YamlScalarText.startOffset(block), text.length).takeWhile { !it.isWhitespace() && it != '#' }.toString()
    }

    /** The first line break at [from] or after it; null when there is none. */
    private fun nextNewline(text: CharSequence, from: Int): Int? = (from until text.length).firstOrNull { text[it] == '\n' }

    private fun lastNewlineBefore(text: CharSequence, offset: Int): Int {
        var i = offset - 1
        while (i >= 0 && text[i] != '\n') i--
        return i
    }
}
