package dev.gaphunter.ansiblecompanion.vault

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.openapi.fileTypes.UnknownFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import dev.gaphunter.ansiblecompanion.detection.YamlScalarText
import org.jetbrains.yaml.YAMLLanguage
import org.jetbrains.yaml.YAMLTokenTypes
import org.jetbrains.yaml.psi.YAMLAnchor
import org.jetbrains.yaml.psi.YAMLBlockScalar
import org.jetbrains.yaml.psi.YAMLFile
import org.jetbrains.yaml.psi.YAMLKeyValue
import org.jetbrains.yaml.psi.YAMLMapping
import org.jetbrains.yaml.psi.YAMLQuotedText
import org.jetbrains.yaml.psi.YAMLScalar
import org.jetbrains.yaml.psi.YAMLSequence
import org.jetbrains.yaml.psi.YAMLSequenceItem
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * What the two Vault actions write into the document, kept apart from the AnAction and its dialog so a platform test
 * (VaultEditorOpsTest) can drive it without a modal Swing dialog.
 *
 * Ansible reads a vault in a YAML file in two forms only: the whole file, or one value tagged `!vault` and written as a
 * block under its key, the way `ansible-vault encrypt_string` prints it. So:
 *
 * - a selection that covers the whole file, or any selection in a file that isn't YAML, is encrypted or decrypted as
 *   it is;
 * - in a YAML file, a selection that picks one value (the value, its content, or its whole `key: value` or `- value`
 *   line) is encrypted to `key: !vault |` and a block indented under the key, and a `!vault` value decrypts back in
 *   place to a YAML string that reads as exactly the decrypted text (see [YamlStrings]);
 * - any other selection in a YAML file is refused with a message, and the document is left alone.
 *
 * A file or a selection that already is a vault isn't encrypted again, and a vault whose content isn't UTF-8 text isn't
 * decrypted into the editor, which would damage it.
 *
 * Each action works out its [Plan] before it asks for the password, so a refusal never costs a password.
 */
object VaultEditorOps {

    /** The selection can't be encrypted or decrypted as it is. The message says why and repeats none of its text. */
    class Refused(message: String) : Exception(message)

    class Plan internal constructor(
        internal val stamp: Long,
        internal val start: Int,
        internal val end: Int,
        internal val input: String,
        internal val slot: ValueSlot?,
    )

    /** A YAML value rewritten after its `key:` or `-`: block lines indented [indent], keeping its anchor and comment. */
    internal class ValueSlot(val indent: Int, val anchor: String?, val comment: String?)

    const val SELECT_TEXT = "Select the text you want to encrypt first."
    const val SELECT_VAULT = "Select a !vault value, or a full block starting with \$ANSIBLE_VAULT;1.1;AES256 or " +
        "\$ANSIBLE_VAULT;1.2;AES256."
    const val SELECT_ONE_VALUE = "In a YAML file, select one value (or its whole line with the key), or the whole " +
        "file. Ansible reads a vault only as a whole file or as a value tagged !vault."
    const val ALREADY_VAULT = "This value is already encrypted (!vault)."
    const val ALREADY_VAULT_FILE = "This is already an Ansible vault. Decrypt it first if you want to encrypt it again."
    const val NOT_TEXT = "The decrypted content isn't UTF-8 text, so the editor can't show it. The file is unchanged."
    const val BROKEN_YAML = "This file has YAML errors. Fix them first, or select the whole file."
    const val IN_FLOW = "This value is inside { } or [ ]. Ansible needs a !vault value written as a block, so put the " +
        "value on a line of its own first."
    const val TOO_MANY_COMMENTS = "This value has more than one comment around it. Move the comments out of it first."
    const val KEEPS_BREAKS = "This block keeps its trailing blank lines (|+ or >+). Change its header to | or |- first, " +
        "or select the whole file."
    const val LEADING_BLANK_LINE = "This block starts with a blank line. Remove it first, or select the whole file."
    const val SPACES_ONLY_LINE = "This block has a line of only spaces. Empty that line first, or select the whole file."
    const val FILE_CHANGED = "The file changed while the password was asked for. Select the text again."

    private const val VAULT_TAG = "!vault"
    private const val VAULT_HEADER = "\$ANSIBLE_VAULT;"
    private val LAST_VAULT_ID = Key.create<String>("dev.gaphunter.ansiblecompanion.vault.lastVaultId")

    fun encryptSelection(project: Project?, editor: Editor, password: String, vaultId: String? = null) =
        encrypt(project, editor, planEncrypt(project, editor), password.toByteArray(Charsets.UTF_8), vaultId)

    fun decryptSelection(project: Project?, editor: Editor, password: String) =
        decrypt(project, editor, planDecrypt(project, editor), password.toCharArray())

    /**
     * The vault ID of the last vault decrypted in this editor's document, offered again when it is encrypted, so a 1.2
     * value keeps its vault ID. Kept on the document only, and it is no secret: it is written in the vault's header.
     */
    fun rememberedVaultId(editor: Editor): String? = editor.document.getUserData(LAST_VAULT_ID)

    /**
     * Encrypt shows for any selection in a YAML or plain text file. In a file of another language (a role can vault a
     * whole JSON, XML or properties file) it shows only for the whole file: a vault in the middle of one isn't valid
     * there, and Ansible doesn't read it.
     */
    fun showsEncrypt(editor: Editor): Boolean {
        val selection = selection(editor) ?: return false
        val fileType = textFileType(editor) ?: return false
        val language = (fileType as? LanguageFileType)?.language
        val anySelection = language == null || language.isKindOf(YAMLLanguage.INSTANCE) || language == PlainTextLanguage.INSTANCE
        return anySelection || isWholeFile(editor.document, selection)
    }

    /** Decrypt shows in a text file of any kind, when the selection touches a vault. */
    fun showsDecrypt(editor: Editor): Boolean =
        selection(editor) != null && textFileType(editor) != null && touchesVault(editor)

    /** The type of the file in [editor], when it is one with text; null for a binary file, and with no file. */
    private fun textFileType(editor: Editor): FileType? =
        FileDocumentManager.getInstance().getFile(editor.document)?.fileType?.takeIf { it == UnknownFileType.INSTANCE || !it.isBinary }

    /** Whether [selection] covers all of [document] but for the whitespace at either end. False when it is all whitespace. */
    private fun isWholeFile(document: Document, selection: TextRange): Boolean =
        trim(document, selection)?.let { it == trim(document, TextRange(0, document.textLength)) } ?: false

    /** The lines the selection touches hold a vault header or a `!vault` tag. */
    private fun touchesVault(editor: Editor): Boolean {
        val document = editor.document
        val selection = editor.selectionModel
        val start = document.getLineStartOffset(document.getLineNumber(selection.selectionStart))
        val end = document.getLineEndOffset(document.getLineNumber(selection.selectionEnd))
        val lines = document.immutableCharSequence.subSequence(start, end)
        return lines.contains(VAULT_HEADER) || lines.contains(VAULT_TAG)
    }

    fun planEncrypt(project: Project?, editor: Editor): Plan {
        val document = editor.document
        val selection = selection(editor) ?: throw Refused(SELECT_TEXT)
        val trimmed = trim(document, selection) ?: throw Refused(SELECT_TEXT)
        if (AnsibleVaultCipher.looksEncrypted(document.text) || AnsibleVaultCipher.looksEncrypted(document.getText(trimmed))) {
            throw Refused(ALREADY_VAULT_FILE)
        }
        val file = if (isWholeFile(document, selection)) null else yamlFile(project, document)
        if (file == null) {
            return Plan(document.modificationStamp, selection.startOffset, selection.endOffset, document.getText(selection), null)
        }
        if (PsiTreeUtil.hasErrorElements(file)) throw Refused(BROKEN_YAML)
        val value = designate(file, document, trimmed)
            ?: throw Refused(if (file.findElementAt(trimmed.startOffset)?.let { inFlowCollection(it) } == true) IN_FLOW else SELECT_ONE_VALUE)
        value.problem?.let { throw Refused(it) }
        if (value.tag == VAULT_TAG) throw Refused(ALREADY_VAULT)
        val scalar = value.scalar
        val secret = yamlValue(scalar)
            ?: throw Refused((scalar as? YAMLBlockScalar)?.let { misreadLines(it) } ?: KEEPS_BREAKS)
        return Plan(document.modificationStamp, value.start, value.end, secret, value.slot)
    }

    fun planDecrypt(project: Project?, editor: Editor): Plan {
        val document = editor.document
        val selection = selection(editor) ?: throw Refused(SELECT_VAULT)
        val trimmed = trim(document, selection) ?: throw Refused(SELECT_VAULT)
        val value = yamlFile(project, document)?.let { designate(it, document, trimmed) }
        if (value != null && value.tag == VAULT_TAG) {
            value.problem?.let { throw Refused(it) }
            val vaultText = YamlScalarText.valueOf(value.scalar)
            if (!AnsibleVaultCipher.looksEncrypted(vaultText)) throw Refused(SELECT_VAULT)
            return Plan(document.modificationStamp, value.start, value.end, vaultText, value.slot)
        }
        // The whole file, a file that isn't YAML, or vault text that isn't a !vault value (for instance one written in
        // place, without the tag, by an earlier version): decrypted as it is.
        val selected = document.getText(selection)
        if (!AnsibleVaultCipher.looksEncrypted(selected)) throw Refused(SELECT_VAULT)
        return Plan(document.modificationStamp, selection.startOffset, selection.endOffset, selected, null)
    }

    fun encrypt(project: Project?, editor: Editor, plan: Plan, password: ByteArray, vaultId: String?) {
        val vault = AnsibleVaultCipher.encrypt(plan.input.toByteArray(Charsets.UTF_8), password, vaultId = vaultId)
        val slot = plan.slot
        val text = if (slot == null) vault else {
            val pad = " ".repeat(slot.indent)
            // The tag goes first: YAML takes either order, but the IDE's YAML support only sees a tag that comes before
            // the anchor.
            val properties = listOfNotNull(VAULT_TAG, slot.anchor).joinToString(" ")
            " $properties |" + (slot.comment?.let { " $it" } ?: "") + "\n" + vault.lines().joinToString("\n") { pad + it }
        }
        write(project, editor, plan, text)
    }

    /**
     * Decrypts and writes the plan. Returns true when only the password as typed, with the spaces at its ends that
     * ansible-vault drops, opened the vault.
     */
    fun decrypt(project: Project?, editor: Editor, plan: Plan, password: CharArray): Boolean {
        // A vault made outside the IDE from a file with Windows line breaks holds CR characters, and an IntelliJ document
        // only takes LF: inserting them as they are fails with an error whose message quotes the characters around the
        // first CR, that is, part of the secret.
        val vaultId = AnsibleVaultCipher.header(plan.input).vaultId
        val stripped = VaultPassword.strip(password)
        var onlyWithEdgeSpaces = false
        val decrypted = try {
            try {
                if (stripped.isEmpty()) throw AnsibleVaultCipher.WrongPassword()
                VaultPassword.withUtf8(stripped) { AnsibleVaultCipher.decrypt(plan.input, it) }
            } catch (wrong: AnsibleVaultCipher.WrongPassword) {
                // Earlier versions encrypted with the password as it was typed, spaces included. ansible-vault strips
                // them, so such a vault opens only with the password as typed, and the action says ansible-vault can't.
                if (stripped.size == password.size) throw wrong
                onlyWithEdgeSpaces = true
                VaultPassword.withUtf8(password) { AnsibleVaultCipher.decrypt(plan.input, it) }
            }
        } finally {
            stripped.fill(Char(0))
        }
        try {
            val plaintext = StringUtil.convertLineSeparators(utf8Text(decrypted) ?: throw Refused(NOT_TEXT))
            val slot = plan.slot
            val text = if (slot == null) plaintext else {
                YamlStrings.value(plaintext, slot.indent, slot.anchor, slot.comment, plan.end == editor.document.textLength)
            }
            write(project, editor, plan, text)
        } finally {
            decrypted.fill(0)
        }
        editor.document.putUserData(LAST_VAULT_ID, vaultId)
        return onlyWithEdgeSpaces
    }

    /**
     * [bytes] as UTF-8 text, or null when they aren't: a lenient reading would put U+FFFD in place of what it can't read.
     * With a NUL in them they are the content of a binary file, whose line breaks the editor would change.
     */
    private fun utf8Text(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
            .takeIf { Char(0) !in it }
    } catch (e: CharacterCodingException) {
        null
    }

    private fun write(project: Project?, editor: Editor, plan: Plan, text: String) {
        val document = editor.document
        if (document.modificationStamp != plan.stamp) throw Refused(FILE_CHANGED)
        WriteCommandAction.runWriteCommandAction(project) {
            document.replaceString(plan.start, plan.end, text)
        }
    }

    private fun selection(editor: Editor): TextRange? {
        val model = editor.selectionModel
        if (!model.hasSelection() || model.selectionStart >= model.selectionEnd) return null
        return TextRange(model.selectionStart, model.selectionEnd)
    }

    /** [range] without the whitespace at either end, or null when it is all whitespace. */
    private fun trim(document: Document, range: TextRange): TextRange? {
        val chars = document.charsSequence
        var start = range.startOffset
        var end = range.endOffset
        while (start < end && chars[start].isWhitespace()) start++
        while (end > start && chars[end - 1].isWhitespace()) end--
        return if (start < end) TextRange(start, end) else null
    }

    private fun yamlFile(project: Project?, document: Document): YAMLFile? {
        // Without a project there is no PSI to read, and the selection is treated as text, as before. The actions always
        // run with a project.
        project ?: return null
        val manager = PsiDocumentManager.getInstance(project)
        manager.commitDocument(document)
        return manager.getPsiFile(document) as? YAMLFile
    }

    private class Designated(
        val scalar: YAMLScalar,
        val tag: String?,
        val start: Int,
        val end: Int,
        val slot: ValueSlot,
        val problem: String?,
    )

    /**
     * The value that [selection] picks, if it picks one: the selection starts at the key or `-`, at the value or at its
     * content, and ends at the content's end, the value's end or the end of a comment after it.
     */
    private fun designate(file: YAMLFile, document: Document, selection: TextRange): Designated? {
        var element: PsiElement? = file.findElementAt(selection.startOffset)
        while (element != null && element !is PsiFile) {
            val scalar = when (element) {
                is YAMLScalar -> element
                is YAMLKeyValue -> element.value as? YAMLScalar
                is YAMLSequenceItem -> element.value as? YAMLScalar
                else -> null
            }
            if (scalar != null) candidate(file, document, scalar, selection)?.let { return it }
            element = element.parent
        }
        return null
    }

    private fun candidate(file: YAMLFile, document: Document, scalar: YAMLScalar, selection: TextRange): Designated? {
        val owner = scalar.parent
        val indicatorEnd = when (owner) {
            is YAMLKeyValue -> owner.key?.let { colonAfter(document, it.textRange.endOffset) } ?: return null
            is YAMLSequenceItem -> owner.textRange.startOffset + 1
            else -> return null
        }
        val chars = document.charsSequence
        val valueEnd = scalar.textRange.startOffset + scalar.text.trimEnd().length
        if (valueEnd <= indicatorEnd) return null

        // Everything between the `:` or `-` and the end of the value: an anchor and comments have to be kept, and the
        // tag is read here too, because YAMLValue.getTag() only finds a tag written before the anchor.
        val leaves = generateSequence(file.findElementAt(indicatorEnd)) { PsiTreeUtil.nextLeaf(it) }
            .takeWhile { it.textRange.startOffset < valueEnd }
            .toList()
        val tags = leaves.filter { it.node.elementType == YAMLTokenTypes.TAG }
        val tag = tags.singleOrNull()
        val anchors = leaves.mapNotNull { PsiTreeUtil.getParentOfType(it, YAMLAnchor::class.java, false) }.distinct()
        val innerComments = leaves.filterIsInstance<PsiComment>().map { it.text.trim() }
        val valueStart = (tags + anchors + scalar).minOf { it.textRange.startOffset }
        if (valueEnd <= valueStart || valueStart < indicatorEnd) return null

        // Where the scalar itself starts, after the anchor and the tag.
        var bodyStart = valueStart
        for (property in tags + anchors) bodyStart = maxOf(bodyStart, property.textRange.endOffset)
        while (bodyStart < valueEnd && (chars[bodyStart] == ' ' || chars[bodyStart] == '\t')) bodyStart++

        val contentStart: Int
        val contentEnd: Int
        when (scalar) {
            is YAMLQuotedText -> {
                contentStart = bodyStart + 1
                contentEnd = valueEnd - 1
            }
            is YAMLBlockScalar -> {
                val newline = StringUtil.indexOf(chars, '\n', bodyStart, valueEnd)
                var first = if (newline < 0) valueEnd else newline + 1
                while (first < valueEnd && chars[first].isWhitespace()) first++
                contentStart = first
                contentEnd = valueEnd
            }
            else -> {
                contentStart = bodyStart
                contentEnd = valueEnd
            }
        }

        // The rest of the value's last line: nothing, spaces, or a comment, which moves to the new value's line. The
        // rewrite takes the spaces too, or they would end up at the end of the block's last line.
        val lineEnd = document.getLineEndOffset(document.getLineNumber(valueEnd))
        val rest = chars.subSequence(valueEnd, lineEnd).toString()
        val trailing = rest.trim()
        val restIsComment = trailing.startsWith("#")
        val replaceEnd = when {
            restIsComment -> valueEnd + rest.trimEnd().length
            trailing.isEmpty() -> lineEnd
            else -> valueEnd
        }

        val starts = setOf(owner.textRange.startOffset, valueStart, bodyStart, contentStart)
        val ends = setOf(contentEnd, valueEnd, replaceEnd)
        if (selection.startOffset !in starts || selection.endOffset !in ends) return null

        val comments = innerComments + listOfNotNull(trailing.takeIf { restIsComment })
        val problem = when {
            inFlowCollection(scalar) -> IN_FLOW
            trailing.isNotEmpty() && !restIsComment -> SELECT_ONE_VALUE
            anchors.size > 1 || tags.size > 1 -> SELECT_ONE_VALUE
            comments.size > 1 -> TOO_MANY_COMMENTS
            else -> null
        }
        val ownerStart = owner.textRange.startOffset
        val column = ownerStart - document.getLineStartOffset(document.getLineNumber(ownerStart))
        return Designated(
            scalar = scalar,
            tag = tag?.text,
            start = indicatorEnd,
            end = replaceEnd,
            slot = ValueSlot(column + 2, anchors.singleOrNull()?.text, comments.singleOrNull()),
            problem = problem,
        )
    }

    /**
     * The text YAML, and so Ansible, reads for [scalar], or null for a block whose text isn't worked out here: one that
     * keeps its trailing blank lines (a `+` in its header), and one with the lines [misreadLines] refuses.
     *
     * The IDE's text value of a block stops at the block's last line with text, whatever the header says. YAML keeps
     * that line's break unless the header has a `-`, and only when the input has one: a block that ends the file
     * without a final line break has none.
     */
    internal fun yamlValue(scalar: YAMLScalar): String? {
        val text = YamlScalarText.valueOf(scalar)
        if (scalar !is YAMLBlockScalar) return text
        val header = blockHeader(scalar) ?: return null
        if ('+' in header || misreadLines(scalar) != null) return null
        val content = text.trimEnd('\n')
        if ('-' in header || content.isEmpty()) return content
        val lastLineEnd = scalar.textRange.startOffset + scalar.text.trimEnd().length
        val contents = scalar.containingFile.viewProvider.contents
        val breakAfter = StringUtil.indexOf(contents, '\n', lastLineEnd, contents.length) >= 0
        return if (breakAfter) content + "\n" else content
    }

    /**
     * The refusal for blank lines whose text the IDE's text value of [scalar] gets wrong, or null when there are none.
     *
     * In IntelliJ IDEA 2025.2.6.2, a `|` block that starts with two blank lines reads with one, and a line of only
     * spaces, longer than the indentation, inside a block joins the line before it. One blank first line reads right,
     * but any blank first line is refused, and so is any line of only spaces in the block or right after it: one rule
     * that covers what was seen and what lies next to it.
     */
    private fun misreadLines(scalar: YAMLBlockScalar): String? {
        // Spaces at the very end, with no line break after them, are the start of the next line, not part of the block.
        val lines = scalar.text.trimEnd(' ', '\t').substringAfter('\n', "").lines()
        val lastText = lines.indexOfLast { it.isNotBlank() }
        if (lastText > 0 && lines.first().isBlank()) return LEADING_BLANK_LINE
        if (lines.take(lastText.coerceAtLeast(0)).any { it.isNotEmpty() && it.isBlank() }) return SPACES_ONLY_LINE
        // The blank lines after the last line with text are read from the file, because the block's own text may leave
        // them out, and YAML reads a line of spaces longer than the indentation there as content.
        val contents = scalar.containingFile.viewProvider.contents
        var lineEnd = StringUtil.indexOf(contents, '\n', scalar.textRange.startOffset + scalar.text.trimEnd().length, contents.length)
        while (lineEnd >= 0) {
            val next = StringUtil.indexOf(contents, '\n', lineEnd + 1, contents.length)
            val line = contents.subSequence(lineEnd + 1, if (next < 0) contents.length else next)
            if (line.isNotBlank()) break
            if (line.isNotEmpty()) return SPACES_ONLY_LINE
            lineEnd = next
        }
        return null
    }

    /** The `|` or `>` that opens [scalar], with its indentation and chomping indicators, or null if there is none. */
    private fun blockHeader(scalar: YAMLBlockScalar): String? {
        val end = scalar.textRange.endOffset
        var leaf: PsiElement? = PsiTreeUtil.firstChild(scalar)
        while (leaf != null && leaf.textRange.startOffset < end) {
            val property = leaf.text.isBlank() || leaf is PsiComment || leaf.node.elementType == YAMLTokenTypes.TAG ||
                PsiTreeUtil.getParentOfType(leaf, YAMLAnchor::class.java, false) != null
            if (!property) {
                val header = leaf.text.takeWhile { !it.isWhitespace() && it != '#' }
                return header.takeIf { it.startsWith("|") || it.startsWith(">") }
            }
            leaf = PsiTreeUtil.nextLeaf(leaf)
        }
        return null
    }

    /** The offset just after the `:` that follows a key, or null when there is none. */
    private fun colonAfter(document: Document, keyEnd: Int): Int? {
        val chars = document.charsSequence
        var at = keyEnd
        while (at < chars.length && (chars[at] == ' ' || chars[at] == '\t')) at++
        return if (at < chars.length && chars[at] == ':') at + 1 else null
    }

    private fun inFlowCollection(element: PsiElement): Boolean {
        var parent: PsiElement? = element.parent
        while (parent != null && parent !is PsiFile) {
            if ((parent is YAMLMapping || parent is YAMLSequence) && parent.text.trimStart().let { it.startsWith("{") || it.startsWith("[") }) {
                return true
            }
            parent = parent.parent
        }
        return false
    }
}
