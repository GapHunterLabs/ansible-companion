package dev.gaphunter.ansiblecompanion.fixes

/** One change to a document: [start] to [end] (exclusive) becomes [replacement]. An insertion when they are equal. */
data class TextEdit(val start: Int, val end: Int, val replacement: String) {
    init {
        require(start in 0..end) { "TextEdit range $start..$end is not a range" }
    }
}

object TextEdits {
    /**
     * [edits] in the order to apply them: the last one in the text first, so applying one never moves the ones still
     * to come. Duplicates collapse into one. An edit that overlaps one already kept, or starts where it starts, is
     * dropped: two changes to the same text can't both be applied, and picking an order for them could corrupt it.
     * An edit that ends where a later one starts touches nothing of it and is kept.
     */
    fun inApplyOrder(edits: Collection<TextEdit>): List<TextEdit> {
        val kept = ArrayList<TextEdit>()
        val byPosition = edits.distinct().sortedWith(compareByDescending<TextEdit> { it.start }.thenByDescending { it.end })
        for (edit in byPosition) {
            val previous = kept.lastOrNull()
            if (previous != null && (edit.start == previous.start || edit.end > previous.start)) continue
            kept += edit
        }
        return kept
    }

    /** [text] with [edits] applied, in [inApplyOrder]. Null if an edit reaches past the end of [text]. */
    fun applyTo(text: CharSequence, edits: Collection<TextEdit>): String? {
        val ordered = inApplyOrder(edits)
        if (ordered.any { it.end > text.length }) return null
        val result = StringBuilder(text)
        for (edit in ordered) result.replace(edit.start, edit.end, edit.replacement)
        return result.toString()
    }
}
