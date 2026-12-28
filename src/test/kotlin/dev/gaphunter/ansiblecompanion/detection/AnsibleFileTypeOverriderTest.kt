package dev.gaphunter.ansiblecompanion.detection

import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** The overrider on real virtual files: what it reads, what it never claims, and that odd files can't break it. */
class AnsibleFileTypeOverriderTest : BasePlatformTestCase() {
    private val overrider = AnsibleFileTypeOverrider()

    private fun typeOf(path: String, text: String) = overrider.getOverriddenFileType(myFixture.addFileToProject(path, text).virtualFile)

    fun `test the path alone claims a role task file`() {
        assertSame(AnsibleYamlFileType, typeOf("roles/web/tasks/main.yml", ""))
    }

    fun `test a playbook outside the known folders is claimed by its content`() {
        assertSame(AnsibleYamlFileType, typeOf("site.yml", "- hosts: all\n  roles:\n    - web\n"))
    }

    fun `test other yaml and other files are left alone`() {
        assertNull(typeOf("k8s/pod.yaml", "apiVersion: v1\nkind: Pod\nmetadata:\n  name: web\n"))
        assertNull(typeOf("notes.txt", "- hosts: all\n"))
        assertNull(typeOf("empty.yml", ""))
    }

    fun `test an upper-case or mixed-case extension is read like a lower-case one`() {
        val play = "- hosts: all\n  roles:\n    - web\n"
        assertSame(AnsibleYamlFileType, typeOf("SITE.YML", play))
        assertSame(AnsibleYamlFileType, typeOf("Deploy.Yaml", play))
        assertNull("not yaml", typeOf("site.yml.bak", play))
        assertNull("other yaml", typeOf("POD.YAML", "apiVersion: v1\nkind: Pod\n"))
    }

    fun `test a file that starts with a utf-8 byte order mark is read past it`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val play = myFixture.tempDirFixture.createFile("bom-site.yml")
        val pod = myFixture.tempDirFixture.createFile("bom-pod.yaml")
        com.intellij.openapi.application.WriteAction.runAndWait<Throwable> {
            play.setBinaryContent(bom + "- hosts: all\n  roles:\n    - web\n".toByteArray())
            pod.setBinaryContent(bom + "apiVersion: v1\nkind: Pod\n".toByteArray())
        }
        assertSame(AnsibleYamlFileType, overrider.getOverriddenFileType(play))
        assertNull(overrider.getOverriddenFileType(pod))
    }

    /**
     * The IDE already drops a byte order mark before the detector sees a file: both the stream the overrider reads and
     * the text the annotators read come without it. The detector drops one too, in case a caller passes raw text.
     */
    fun `test the IDE hands over a file's text without its byte order mark`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val file = myFixture.tempDirFixture.createFile("bom-text.yml")
        com.intellij.openapi.application.WriteAction.runAndWait<Throwable> {
            file.setBinaryContent(bom + "- hosts: all\n".toByteArray())
        }
        assertEquals("the stream", "- hosts: all\n", String(file.inputStream.use { it.readBytes() }, Charsets.UTF_8))
        assertEquals("the PSI text", "- hosts: all\n", com.intellij.psi.PsiManager.getInstance(project).findFile(file)!!.text)
    }

    fun `test a binary file named yml doesn't break it`() {
        val file = myFixture.tempDirFixture.createFile("blob.yml")
        com.intellij.openapi.application.WriteAction.runAndWait<Throwable> {
            file.setBinaryContent(ByteArray(10_000) { (it * 31).toByte() })
        }
        assertNull(overrider.getOverriddenFileType(file))
    }

    /** It reads the first 4096 bytes only: a signal after that isn't seen. Documented limit, not a promise. */
    fun `test only the head of the file is read`() {
        val head = "# " + "x".repeat(4_200) + "\n"
        assertNull(typeOf("late.yml", head + "- hosts: all\n  roles:\n    - web\n"))
    }

    /** The 4096-byte cut can fall inside a multi-byte character; that must not break the read. */
    fun `test a cut in the middle of a utf-8 character`() {
        val head = "- hosts: all\n  roles:\n    - web\n# "
        val text = head + "x".repeat(4095 - head.length) + "\u00f1\u00f1 \ud83d\ude80\n"
        assertSame(AnsibleYamlFileType, typeOf("cut.yml", text))
        assertNull(typeOf("cut2.yml", "# " + "x".repeat(4093) + "\u00f1\n- hosts: all\n  roles:\n    - web\n"))
    }
}
