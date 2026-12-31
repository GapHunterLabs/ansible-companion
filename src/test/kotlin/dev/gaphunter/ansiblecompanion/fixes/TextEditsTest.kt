package dev.gaphunter.ansiblecompanion.fixes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The order a batch of fixes is applied in, and which edits are dropped because they would touch the same text. */
class TextEditsTest {

    @Test
    fun `edits are applied last first, so earlier offsets stay right`() {
        val edits = listOf(TextEdit(0, 1, "A"), TextEdit(4, 5, "E"), TextEdit(2, 3, "C"))
        assertEquals(listOf(4, 2, 0), TextEdits.inApplyOrder(edits).map { it.start })
        assertEquals("AbCdE", TextEdits.applyTo("abcde", edits))
    }

    @Test
    fun `an edit ending where the next one starts is kept`() {
        // A value replaced at 3..5 and a line inserted right after it, at 5: the shape of two fixes on one task.
        val edits = listOf(TextEdit(3, 5, "true"), TextEdit(5, 5, "\n  no_log: true"))
        assertEquals("ab:true\n  no_log: true", TextEdits.applyTo("ab:no", edits))
    }

    @Test
    fun `overlapping edits keep only the later one in the text`() {
        val kept = TextEdits.inApplyOrder(listOf(TextEdit(2, 6, "x"), TextEdit(4, 8, "y")))
        assertEquals(listOf(TextEdit(4, 8, "y")), kept)
    }

    @Test
    fun `an edit inside another is dropped`() {
        val kept = TextEdits.inApplyOrder(listOf(TextEdit(0, 10, "x"), TextEdit(3, 4, "y")))
        assertEquals(listOf(TextEdit(3, 4, "y")), kept)
    }

    @Test
    fun `two insertions at one offset keep only one, since their order is a guess`() {
        val kept = TextEdits.inApplyOrder(listOf(TextEdit(5, 5, "a"), TextEdit(5, 5, "b")))
        assertEquals(1, kept.size)
    }

    @Test
    fun `an insertion where a replacement starts is dropped`() {
        val kept = TextEdits.inApplyOrder(listOf(TextEdit(5, 5, "a"), TextEdit(5, 7, "b")))
        assertEquals(listOf(TextEdit(5, 7, "b")), kept)
    }

    @Test
    fun `the same edit twice is applied once`() {
        val edit = TextEdit(1, 1, "!")
        assertEquals("a!b", TextEdits.applyTo("ab", listOf(edit, edit)))
    }

    @Test
    fun `no edits leave the text as it is`() {
        assertEquals(emptyList<TextEdit>(), TextEdits.inApplyOrder(emptyList()))
        assertEquals("abc", TextEdits.applyTo("abc", emptyList()))
        assertEquals("", TextEdits.applyTo("", listOf(TextEdit(0, 0, ""))))
    }

    @Test
    fun `an edit at the very end of the text is applied, one past it is refused`() {
        assertEquals("abc!", TextEdits.applyTo("abc", listOf(TextEdit(3, 3, "!"))))
        assertNull(TextEdits.applyTo("abc", listOf(TextEdit(3, 4, "!"))))
        assertNull("one bad edit refuses the batch", TextEdits.applyTo("abc", listOf(TextEdit(0, 1, "A"), TextEdit(4, 4, "!"))))
    }

    @Test
    fun `a range that ends before it starts, or starts below zero, is rejected when built`() {
        assertThrows(IllegalArgumentException::class.java) { TextEdit(3, 2, "x") }
        assertThrows(IllegalArgumentException::class.java) { TextEdit(-1, 0, "x") }
    }
}
