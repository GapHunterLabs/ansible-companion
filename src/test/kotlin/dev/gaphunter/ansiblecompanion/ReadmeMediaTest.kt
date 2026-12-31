package dev.gaphunter.ansiblecompanion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every file of docs/media the README shows or links is in the repository, under the very name it is linked by. The
 * names are compared with their case: GitHub tells `Hero.gif` from `hero.gif`, and a Windows or macOS disk doesn't.
 */
class ReadmeMediaTest {

    /** The paths under docs/media that [text] links, as Markdown or HTML, without what follows a `#` or a `?`. */
    private fun linkedMedia(text: String): Set<String> =
        Regex("""(?:]\(\s*<?|(?:src|href)\s*=\s*["'])(?:\./)?(docs/media/[^)\s"'>#?]*)""").findAll(text).map { it.groupValues[1] }.toSet()

    private fun mediaFiles(): Set<String> =
        File("docs/media").listFiles().orEmpty().filter { it.isFile }.map { "docs/media/${it.name}" }.toSet()

    @Test
    fun `every file of docs media the README links is there`() {
        val linked = linkedMedia(File("README.md").readText())
        assertTrue("found no link to the GIF at the top of the README, so the scan is broken: $linked", "docs/media/hero.gif" in linked)
        assertEquals("linked in the README, missing in docs/media", emptySet<String>(), linked - mediaFiles())
    }

    @Test
    fun `a missing file, another case and a folder are caught`() {
        val text = """
            ![a](docs/media/hero.gif) [b](docs/media/Hero.gif) [c](docs/media/gone.gif "title") [d](docs/media/)
        """.trimIndent()
        assertEquals(setOf("docs/media/Hero.gif", "docs/media/gone.gif", "docs/media/"), linkedMedia(text) - mediaFiles())
    }

    @Test
    fun `each way to write a link is read, and text that isn't one is not`() {
        val text = """
            [a](./docs/media/a.gif) ![b](<docs/media/b.gif>) <img src="docs/media/c.png"> <a href='docs/media/d.gif'>d</a>
            [e](docs/media/e.gif#t=1) docs/media/plain.gif [f](https://example.com/docs/media/f.gif) [g](other/g.gif)
        """.trimIndent()
        assertEquals(setOf("a.gif", "b.gif", "c.png", "d.gif", "e.gif").map { "docs/media/$it" }.toSet(), linkedMedia(text))
        assertEquals(emptySet<String>(), linkedMedia(""))
    }
}
