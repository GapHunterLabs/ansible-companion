package dev.gaphunter.ansiblecompanion.report

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import java.io.IOException
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path

/** One accepted finding, as the baseline file stores it. */
data class BaselineEntry(val path: String, val check: String, val module: String, val task: String)

/** The baseline file can't be used; the message names the file and what is wrong, never a value it holds. */
class InvalidBaselineException(message: String) : Exception(message)

/**
 * The findings a team accepted, kept in [FILE_NAME] in the project folder so it can be committed and reviewed.
 *
 * An entry is the finding's path, check, module and task name: no line, so lines above it can move, and no value from
 * the task. Each entry accepts one finding, so a second copy of an accepted task is new. A task with no name can't be
 * accepted: nothing in its entry would tell it from another task that uses the same module, so accepting one that sets
 * a password would hide the next one. The file is read strictly: anything this version doesn't understand is rejected
 * with the member at fault, never ignored.
 */
object SafetyBaseline {
    const val FILE_NAME = ".gaphunter-ansible-baseline.json"

    const val MAX_BYTES = 8 * 1024 * 1024

    private val MEMBERS = listOf("path", "check", "module", "task")

    private val ORDER = compareBy<BaselineEntry>({ it.path }, { it.check }, { it.module }, { it.task })

    private val BYTE_ORDER_MARK = 0xFEFF.toChar().toString()

    private const val NAMELESS = "only a task with a name can be in the baseline"

    private val POSITION = Regex("line (\\d+) column (\\d+)")

    fun entryOf(finding: ProjectFinding) = BaselineEntry(finding.path, finding.kind, finding.module, finding.task)

    /** Whether the baseline can hold [finding]: only when its task has a name. */
    fun canAccept(finding: ProjectFinding): Boolean = finding.task.isNotBlank()

    /** The baseline file for the [findings] it can hold (see [canAccept]); the others are left out. */
    fun render(findings: List<ProjectFinding>): String {
        val entries = findings.filter(::canAccept).map(::entryOf).sortedWith(ORDER).map {
            mapOf("path" to it.path, "check" to it.check, "module" to it.module, "task" to it.task)
        }
        return Json.write(mapOf("version" to 1, "findings" to entries)) + "\n"
    }

    /** The entries of a baseline file, or [InvalidBaselineException] naming what is wrong. */
    fun parse(bytes: ByteArray): List<BaselineEntry> {
        if (bytes.size > MAX_BYTES) invalid("is over 8 MB")
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
                .removePrefix(BYTE_ORDER_MARK)
        } catch (e: CharacterCodingException) {
            invalid("isn't UTF-8")
        }
        if (text.isBlank()) invalid("is empty")
        // A new JsonReader is strict: no comments, single quotes, unquoted names or a second value after the first.
        val reader = JsonReader(StringReader(text))
        return try {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) invalid("must be a JSON object")
            val entries = readFile(reader)
            if (reader.peek() != JsonToken.END_DOCUMENT) invalid("isn't valid JSON: there is more after the object")
            entries
        } catch (e: IOException) {
            // Gson's messages give a position and a JSON path, never a value; only the position is kept.
            val position = POSITION.find(e.message.orEmpty())
            invalid(if (position == null) "isn't valid JSON" else "isn't valid JSON (line ${position.groupValues[1]}, column ${position.groupValues[2]})")
        }
    }

    /**
     * [report] without the findings [baseline] accepts, with how many it accepted and how many entries matched none. An
     * entry for a file that couldn't be checked isn't counted among those: its finding may still be there.
     */
    fun apply(report: SafetyReport, baseline: List<BaselineEntry>): SafetyReport {
        val left = baseline.groupingBy { it }.eachCount().toMutableMap()
        val kept = report.findings.filter { finding ->
            val entry = entryOf(finding)
            val count = left[entry] ?: 0
            if (count > 0) left[entry] = count - 1
            count == 0
        }
        val unread = report.filesNotReadAsYaml.toSet()
        val gone = left.filterKeys { it.path !in unread }.values.sum()
        return report.copy(findings = kept, baseline = BaselineSummary(report.findings.size - kept.size, gone))
    }

    /**
     * The baseline in [root], or null when there is none. One being edited in the IDE is read as it is on screen, with the
     * edits not saved yet. Otherwise a folder on disk is read from disk, not from the IDE's copy, so a baseline changed by
     * a checkout or another tool is the one used.
     */
    fun read(root: VirtualFile): List<BaselineEntry>? {
        unsavedText(root)?.let { return parse(it.toByteArray(Charsets.UTF_8)) }
        val bytes = try {
            val folder = diskFolder(root)
            if (folder != null) {
                val path = folder.resolve(FILE_NAME)
                when {
                    !Files.exists(path) -> return null
                    Files.isDirectory(path) -> invalid("is a folder, not a file")
                    Files.size(path) > MAX_BYTES -> invalid("is over 8 MB")
                    else -> Files.readAllBytes(path)
                }
            } else {
                val file = ApplicationManager.getApplication().runReadAction(Computable { root.findChild(FILE_NAME) }) ?: return null
                when {
                    file.isDirectory -> invalid("is a folder, not a file")
                    file.length > MAX_BYTES -> invalid("is over 8 MB")
                    else -> file.contentsToByteArray()
                }
            }
        } catch (e: IOException) {
            invalid("couldn't be read: ${e.message ?: e.javaClass.simpleName}")
        }
        return parse(bytes)
    }

    /** The text of the baseline in [root] when it is open in the IDE with edits not saved to the file yet, or null. */
    private fun unsavedText(root: VirtualFile): String? = ApplicationManager.getApplication().runReadAction(
        Computable {
            val file = root.findChild(FILE_NAME) ?: return@Computable null
            unsavedDocument(file)?.text
        },
    )

    private fun unsavedDocument(file: VirtualFile): Document? {
        val documents = FileDocumentManager.getInstance()
        return documents.getCachedDocument(file)?.takeIf { documents.isDocumentUnsaved(it) }
    }

    /**
     * Writes [findings] as the baseline in [root], replacing the one there, edits not saved yet included. One over
     * [MAX_BYTES] isn't written, because it couldn't be read back.
     */
    fun save(root: VirtualFile, findings: List<ProjectFinding>) {
        val bytes = render(findings).toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) throw IOException("it would be over 8 MB, and a baseline that big can't be read back")
        // A baseline created on disk by another tool may not be known to the IDE yet; without this the IDE would try to
        // create it again and fail.
        diskFolder(root)?.let { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it.resolve(FILE_NAME)) }
        WriteAction.computeAndWait<Unit, IOException> {
            val existing = root.findChild(FILE_NAME)
            if (existing != null && existing.isDirectory) throw IOException("a folder has that name")
            // Edits still unsaved would clash with this write, and the IDE would ask which of the two to keep. They go to
            // the file first and are replaced with it.
            existing?.let(::unsavedDocument)?.let { FileDocumentManager.getInstance().saveDocument(it) }
            (existing ?: root.createChildData(SafetyBaseline, FILE_NAME)).setBinaryContent(bytes)
        }
    }

    /**
     * [root] as a folder on disk, or null when it has none. A file system can count as local and still have no disk
     * path, as the in-memory one does, so the test is whether the path can be made.
     */
    private fun diskFolder(root: VirtualFile): Path? {
        if (!root.isInLocalFileSystem) return null
        return try {
            root.toNioPath()
        } catch (e: UnsupportedOperationException) {
            null
        }
    }

    private fun readFile(reader: JsonReader): List<BaselineEntry> {
        var version: String? = null
        var entries: List<BaselineEntry>? = null
        val seen = mutableSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            if (name != "version" && name != "findings") invalid("has an unknown member ${quoted(name)}")
            if (!seen.add(name)) invalid("$name appears twice")
            if (name == "version") version = readVersion(reader) else entries = readEntries(reader)
        }
        reader.endObject()
        if (version == null) invalid("version is missing")
        return entries ?: invalid("findings is missing")
    }

    private fun readVersion(reader: JsonReader): String {
        if (reader.peek() != JsonToken.NUMBER) invalid("version must be a number")
        val version = reader.nextString()
        if (version != "1") {
            val shown = if (version.length in 1..9 && version.all { it in '0'..'9' }) "version $version" else "this version"
            invalid("$shown isn't supported; this Ansible Companion reads version 1")
        }
        return version
    }

    private fun readEntries(reader: JsonReader): List<BaselineEntry> {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) invalid("findings must be a list")
        val entries = mutableListOf<BaselineEntry>()
        reader.beginArray()
        while (reader.hasNext()) entries += readEntry(reader, entries.size)
        reader.endArray()
        return entries
    }

    private fun readEntry(reader: JsonReader, index: Int): BaselineEntry {
        val at = "findings[$index]"
        if (reader.peek() != JsonToken.BEGIN_OBJECT) invalid("$at must be an object")
        val values = mutableMapOf<String, String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            if (name !in MEMBERS) invalid("$at has an unknown member ${quoted(name)}")
            if (name in values) invalid("$at.$name appears twice")
            if (reader.peek() != JsonToken.STRING) invalid("$at.$name must be a string")
            values[name] = reader.nextString()
        }
        reader.endObject()
        for (member in MEMBERS) {
            val value = values[member] ?: invalid("$at.$member is missing")
            if (value.isBlank()) invalid("$at.$member is empty" + if (member == "task") ": $NAMELESS" else "")
        }
        return BaselineEntry(values.getValue("path"), values.getValue("check"), values.getValue("module"), values.getValue("task"))
    }

    // A member's name, not its value: short, and with no quote that could end the quoted text early.
    private fun quoted(name: String): String {
        val clean = name.filter { it >= ' ' && it != '"' }
        return "\"" + (if (clean.length > 40) clean.take(40) + "..." else clean) + "\""
    }

    private fun invalid(problem: String): Nothing = throw InvalidBaselineException("$FILE_NAME $problem")
}
