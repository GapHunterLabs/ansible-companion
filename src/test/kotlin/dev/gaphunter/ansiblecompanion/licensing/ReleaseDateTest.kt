package dev.gaphunter.ansiblecompanion.licensing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Marketplace rejects a new release-version that keeps the release-date of an earlier one, and a patch that changes the date
 * of its minor. The date is inside the plugin ZIP, so without this test the mistake shows up only at the upload.
 *
 * It fails from the moment the version moves to a new minor until plugin.xml has a later date. Asking for a later date, and not
 * only for a different one, is a rule of this test: I haven't checked whether Marketplace needs it. The test can't tell whether
 * the date is the day of the upload.
 */
class ReleaseDateTest {

    private fun problem(version: String, releaseVersion: String, date: String, changelog: String, known: Map<String, String> = FIRST_RELEASE_DATES): String? {
        if (!Regex("""\d{8}""").matches(date)) return "release-date must be yyyyMMdd, was '$date'"
        val released = HEADING.findAll(changelog).map { it.groupValues }.filter { it[1] != version }.map { it[2] + it[3] }.toSet()
        (released - known.keys).minOrNull()?.let {
            return "FIRST_RELEASE_DATES has no date for release-version $it: add the release-date its first release had"
        }
        known[releaseVersion]?.let { first ->
            return if (date == first) null else "release-version $releaseVersion was first released with release-date $first, and plugin.xml has $date: a patch keeps the date of its minor"
        }
        val last = known.maxByOrNull { it.value } ?: return null
        return if (date > last.value) null else "release-date $date isn't later than ${last.value}, the date of release-version ${last.key}: set it to the day release-version $releaseVersion is uploaded"
    }

    @Test
    fun `plugin xml has the release date this version needs`() {
        val descriptor = Regex("""<product-descriptor[^>]*/>""").find(File("src/main/resources/META-INF/plugin.xml").readText())?.value
        assertNotNull("plugin.xml has no product-descriptor", descriptor)
        fun attribute(name: String) = Regex("""$name="([^"]*)"""").find(descriptor!!)?.groupValues?.get(1).orEmpty()
        val version = File("gradle.properties").readLines().first { it.startsWith("version") }.substringAfter("=").trim()
        problem(version, attribute("release-version"), attribute("release-date"), File("CHANGELOG.md").readText())?.let { fail(it) }
    }

    @Test
    fun `a new minor can't keep the date of an earlier one`() {
        val changelog = "## [Unreleased]\n\n## [2026.6.2]\n\n## [2026.6.0]\n\n## [0.1.5]\n"
        assertEquals(
            "release-date 20261019 isn't later than 20261019, the date of release-version 20266: set it to the day release-version 20267 is uploaded",
            problem("2026.7.0", "20267", "20261019", changelog),
        )
        assertNotNull("the date of an older minor", problem("2026.7.0", "20267", "20260926", changelog))
        assertNotNull("the day before the last minor", problem("2026.7.0", "20267", "20261018", changelog))
        assertNull("the day after the last minor", problem("2026.7.0", "20267", "20261020", changelog))
    }

    @Test
    fun `a patch keeps the date of its minor`() {
        val changelog = "## [Unreleased]\n\n## [2026.6.0]\n"
        assertNull(problem("2026.6.3", "20266", "20261019", changelog))
        assertEquals(
            "release-version 20266 was first released with release-date 20261019, and plugin.xml has 20261020: a patch keeps the date of its minor",
            problem("2026.6.3", "20266", "20261020", changelog),
        )
    }

    @Test
    fun `every released minor needs its date in the list, except the version being released`() {
        val released = "## [Unreleased]\n\n## [2026.7.0]\n\n## [2026.6.0]\n"
        val missing = "FIRST_RELEASE_DATES has no date for release-version 20267: add the release-date its first release had"
        assertEquals("the next minor", missing, problem("2026.8.0", "20268", "20270201", released))
        assertEquals("a patch", missing, problem("2026.7.1", "20267", "20270110", released))
        assertNull("its own release", problem("2026.7.0", "20267", "20270110", released))
        val dates = FIRST_RELEASE_DATES + ("20267" to "20270110")
        assertNotNull("the next minor with the date of 2026.7.0", problem("2026.8.0", "20268", "20270110", released, dates))
        assertNull("the next minor with its own date", problem("2026.8.0", "20268", "20270201", released, dates))
    }

    @Test
    fun `a date that isn't eight digits is rejected`() {
        for (date in listOf("", " ", "2026", "2026-12-31", "202612310")) {
            assertEquals("release-date must be yyyyMMdd, was '$date'", problem("2026.7.0", "20267", date, ""))
        }
    }

    @Test
    fun `the list of dates is well formed and grows with each minor`() {
        assertTrue(FIRST_RELEASE_DATES.values.all { Regex("""\d{8}""").matches(it) })
        assertEquals(FIRST_RELEASE_DATES.values.toSortedSet().toList(), FIRST_RELEASE_DATES.values.toList())
    }

    private companion object {
        val HEADING = Regex("""(?m)^## \[((\d{4})\.(\d+)\.\d+)]""")

        /** release-version to the release-date in plugin.xml at the tag of the first release of that minor. */
        val FIRST_RELEASE_DATES = mapOf(
            "20261" to "20260804",
            "20262" to "20260816",
            "20263" to "20260917",
            "20264" to "20260920",
            "20265" to "20260926",
            "20266" to "20261019",
        )
    }
}
