package dev.gaphunter.ansiblecompanion.security

import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import dev.gaphunter.ansiblecompanion.detection.YamlScalarText
import org.jetbrains.yaml.psi.YAMLAlias
import org.jetbrains.yaml.psi.YAMLAnchor
import org.jetbrains.yaml.psi.YAMLDocument
import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLSequence
import org.jetbrains.yaml.psi.YAMLValue
import java.util.IdentityHashMap

/**
 * Values YAML shares through anchors, read the way Ansible's YAML loader reads them, for one task at a time.
 *
 * An alias (`*shared`) stands for the value of the most recent anchor of that name (`&shared`) before it in the same
 * document. A merge key (`<<: *defaults`, `<<: [*a, *b]`) brings the keys of other mappings into a mapping: a key the
 * mapping writes itself wins, and among the merged mappings the earlier one wins.
 *
 * What can't be read is never guessed: an alias with no anchor before it, a merge of something that isn't a mapping, a
 * mapping that merges itself, a mapping with more than one merge key, merges nested deeper than [MAX_MERGE_DEPTH], or
 * more steps than [MAX_STEPS] leave [complete]
 * false, and a check that warns because something is missing says nothing then. Keys of a merged mapping that comes
 * after one that couldn't be read aren't taken either: the unread one might have set them first. Each mapping is
 * worked out once, so anchors that merge one another many times over can't make the work grow without bound.
 */
internal class YamlSharedValues {
    /** False once something shared couldn't be read in full. */
    var complete = true
        private set

    private var steps = 0

    private class Entries(val keyValues: List<YAMLKeyValue>, val complete: Boolean)

    private val entriesOf = IdentityHashMap<YAMLMapping, Entries>()

    private val inProgress = HashSet<YAMLMapping>()

    /** [value] itself, or the value its alias stands for; null when it has none. */
    fun resolve(value: YAMLValue?): YAMLValue? {
        var current = YamlScalarText.unwrap(value)
        var hops = 0
        while (current is YAMLAlias) {
            if (++hops > MAX_ALIAS_HOPS || !step()) return incomplete()
            current = YamlScalarText.unwrap(anchoredValue(current)) ?: return incomplete()
        }
        return current
    }

    /**
     * The entries of [mapping] as Ansible reads them: the keys it writes itself, in order and duplicates included as
     * they are written, then each merged key it doesn't write.
     */
    fun entries(mapping: YAMLMapping?): List<YAMLKeyValue> {
        val read = read(mapping)
        if (!read.complete) complete = false
        return read.keyValues
    }

    private fun read(mapping: YAMLMapping?): Entries {
        if (mapping == null) return Entries(emptyList(), true)
        entriesOf[mapping]?.let { return it }
        // A mapping already being read is merging itself. Merges nested deeper than any real playbook's end here, so
        // the reading never runs out of stack.
        if (!step() || inProgress.size >= MAX_MERGE_DEPTH || !inProgress.add(mapping)) return Entries(emptyList(), false)
        val own = mapping.keyValues.filter { it.keyText != AnsibleTaskKeywords.MERGE_KEY }
        val merges = mapping.keyValues.filter { it.keyText == AnsibleTaskKeywords.MERGE_KEY }
        val written = own.mapTo(HashSet()) { it.keyText }
        val merged = LinkedHashMap<String, YAMLKeyValue>()
        // Two merge keys in one mapping are read in an order this doesn't guess at.
        var readInFull = merges.size <= 1
        if (readInFull) {
            for (source in merges.flatMap { mergedSources(it.value) }) {
                val sourceEntries = source?.let { read(it) } ?: Entries(emptyList(), false)
                // Within one mapping a duplicate key's last value wins.
                for ((name, kv) in sourceEntries.keyValues.associateBy { it.keyText }) {
                    if (name !in written) merged.putIfAbsent(name, kv)
                }
                // What else this source holds is unknown, and it might hide the same keys of the sources after it.
                if (!sourceEntries.complete) {
                    readInFull = false
                    break
                }
            }
        }
        inProgress.remove(mapping)
        return Entries(own + merged.values, readInFull).also { entriesOf[mapping] = it }
    }

    /** The mappings a merge key brings in, in order; null in place of one that isn't a mapping or can't be read. */
    private fun mergedSources(value: YAMLValue?): List<YAMLMapping?> = when (val resolved = resolve(value)) {
        is YAMLMapping -> listOf(resolved)
        is YAMLSequence -> resolved.items.map { item -> resolve(item.value) as? YAMLMapping }
        else -> listOf(null)
    }

    private fun anchoredValue(alias: YAMLAlias): YAMLValue? {
        val name = alias.aliasName
        val document = PsiTreeUtil.getParentOfType(alias, YAMLDocument::class.java) ?: return null
        val start = alias.textRange.startOffset
        return anchorsOf(document)[name]?.lastOrNull { it.start < start }?.anchor?.markedValue
    }

    private class AnchorAt(val start: Int, val anchor: YAMLAnchor)

    /**
     * The anchors of [document] by name, in the order they are written. Every task with an alias asks for them, so they
     * are kept until the file changes: finding them again for each task of a long file took seconds.
     */
    private fun anchorsOf(document: YAMLDocument): Map<String, List<AnchorAt>> =
        CachedValuesManager.getCachedValue(document) {
            val byName = PsiTreeUtil.findChildrenOfType(document, YAMLAnchor::class.java)
                .groupBy({ it.name.orEmpty() }, { AnchorAt(it.textRange.startOffset, it) })
            CachedValueProvider.Result.create(byName, document.containingFile)
        }

    private fun step(): Boolean = ++steps <= MAX_STEPS

    private fun incomplete(): Nothing? {
        complete = false
        return null
    }

    private companion object {
        /** An alias to an alias is legal; more than this many in a row is not a real playbook. */
        const val MAX_ALIAS_HOPS = 16

        /** Aliases and mappings read for one task; real tasks need a handful. */
        const val MAX_STEPS = 2_000

        /** Mappings merged into one another in a chain; real playbooks nest two or three. */
        const val MAX_MERGE_DEPTH = 64
    }
}
