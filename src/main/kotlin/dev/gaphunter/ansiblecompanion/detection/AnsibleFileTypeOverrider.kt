package dev.gaphunter.ansiblecompanion.detection

import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.impl.FileTypeOverrider
import com.intellij.openapi.vfs.VirtualFile

private const val HEAD_BYTES = 4096

/**
 * Where AnsibleFileDetector meets the platform: without this, any
 * .yml/.yaml stays plain YAML, and the alternative of claiming every
 * YAML file as Ansible breaks the files of other tools.
 *
 * Avoids reading the file when the path alone is already enough (a role's
 * tasks/handlers/etc. folder, or a playbooks folder). It reads the first
 * bytes only for the ambiguous case, and when the read fills them it drops
 * the line the cut falls in, which can't be read whole. The extension is compared in lower
 * case, as AnsibleFileDetector does, so SITE.YML is read like site.yml.
 */
class AnsibleFileTypeOverrider : FileTypeOverrider {
    override fun getOverriddenFileType(file: VirtualFile): FileType? {
        if (AnsibleFileDetector.pathAloneSignalsAnsible(file.path)) return AnsibleYamlFileType

        val name = file.name.lowercase()
        if (!name.endsWith(".yml") && !name.endsWith(".yaml")) return null
        if (AnsiblePsiFiles.isInStandaloneRole(file)) return AnsibleYamlFileType

        val head = try {
            // Deliberately NOT file.contentsToByteArray(): that path calls
            // back into FileTypeManagerImpl.getFileTypeByFile(), which
            // re-invokes every registered FileTypeOverrider (including this
            // one) -> unbounded recursion / StackOverflowError, confirmed by
            // a real test failure. getInputStream() reads raw bytes without
            // touching file-type resolution at all.
            file.inputStream.use { stream ->
                val bytes = stream.readNBytes(HEAD_BYTES)
                val text = String(bytes, Charsets.UTF_8)
                // A full read may stop inside a line, and a line cut short (`web2: nu` for `web2: null`) must not
                // decide. A head with no line break at all is read as it is.
                if (bytes.size == HEAD_BYTES) text.substringBeforeLast('\n', text) else text
            }
        } catch (e: Exception) {
            return null
        }

        return if (AnsibleFileDetector.looksLikeAnsible(file.path, head)) AnsibleYamlFileType else null
    }
}
