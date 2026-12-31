package dev.gaphunter.ansiblecompanion.licensing

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The migration notice is stamped with the plugin version, which the build writes into a resource of the plugin: no
 * platform lookup, whose API differs across the supported IDE versions. A resource the build didn't fill in reads as
 * unknown, never as a version.
 */
class PluginVersionResourceTest {

    @Test
    fun `the built resource holds the version from gradle properties`() {
        val version = File("gradle.properties").readLines().first { it.startsWith("version") }.substringAfter("=").trim()
        assertEquals(version, MigrationProNotice.builtVersion())
    }

    @Test
    fun `a missing, blank or unfilled resource reads as unknown`() {
        assertEquals("unknown", MigrationProNotice.versionFrom(null))
        assertEquals("unknown", MigrationProNotice.versionFrom(""))
        assertEquals("unknown", MigrationProNotice.versionFrom("# only a comment\n"))
        assertEquals("unknown", MigrationProNotice.versionFrom("version=\n"))
        assertEquals("unknown", MigrationProNotice.versionFrom("version=   \n"))
        assertEquals("not expanded by the build", "unknown", MigrationProNotice.versionFrom("version=\${version}\n"))
        assertEquals("another key", "unknown", MigrationProNotice.versionFrom("pluginVersion=2026.7.0\n"))
    }

    @Test
    fun `a filled resource reads as its version`() {
        assertEquals("2026.7.0", MigrationProNotice.versionFrom("version=2026.7.0\n"))
        assertEquals("spaces around the value", "2026.7.0", MigrationProNotice.versionFrom("version = 2026.7.0 \n"))
        assertEquals("a comment before it", "2026.7.1", MigrationProNotice.versionFrom("# filled in by the build\nversion=2026.7.1"))
    }
}
