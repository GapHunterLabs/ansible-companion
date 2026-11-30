package dev.gaphunter.ansiblecompanion.licensing

import com.intellij.openapi.actionSystem.DataContext
import dev.gaphunter.ansiblecompanion.completion.CheckLicense
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The Marketplace descriptor and the license check have to agree, or a bought license never unlocks Pro (or the upload is
 * rejected). Each value is read from the files and the compiled class, never from a copy in this test.
 */
class LicenseDescriptorTest {

    private val xml = File("src/main/resources/META-INF/plugin.xml").readText()
    private val descriptor = Regex("""<product-descriptor[^>]*/>""").find(xml)?.value

    private fun attribute(name: String) = Regex("""$name="([^"]*)"""").find(descriptor!!)?.groupValues?.get(1)

    /** A `const val` is copied into a test class when it compiles: read the value compiled into CheckLicense instead. */
    private fun compiledProductCode(): String =
        CheckLicense::class.java.getDeclaredField("PRODUCT_CODE").apply { isAccessible = true }.get(null) as String

    @Test
    fun `the descriptor exists and is optional, so the free features keep working`() {
        assertNotNull("plugin.xml has no product-descriptor", descriptor)
        assertEquals("true", attribute("optional"))
    }

    @Test
    fun `the descriptor code and the license check code are the same`() {
        val code = attribute("code")
        assertTrue("the code can't be blank", !code.isNullOrBlank())
        assertEquals(code, compiledProductCode())
    }

    /** Marketplace rejects an update whose release-version doesn't share the leading digits of the version (2026.6.x -> 20266). */
    @Test
    fun `the release version follows the plugin version and the release date is a real date`() {
        val version = File("gradle.properties").readLines().first { it.startsWith("version") }.substringAfter("=").trim()
        val (year, minor) = Regex("""^(\d{4})\.(\d+)\.""").find(version)!!.destructured
        assertEquals("release-version for $version", year + minor, attribute("release-version"))
        val date = attribute("release-date")
        assertTrue("release-date must be yyyyMMdd, was $date", date != null && Regex("""\d{8}""").matches(date))
        val parsed = LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE)
        assertTrue("release-date $parsed is before the first paid release", !parsed.isBefore(LocalDate.of(2026, 8, 4)))
    }

    /**
     * The "Register" dialog reads the product to preselect and the reason it was opened from the DataContext, as in
     * JetBrains's reference implementation. Without them the buyer has to find Ansible Companion Pro in the list.
     */
    @Test
    fun `the license dialog gets the product code and the message`() {
        val method = CheckLicense::class.java.getDeclaredMethod("asDataContext", String::class.java, String::class.java)
        method.isAccessible = true
        val context = method.invoke(CheckLicense, "PCODE", "why it opened") as DataContext
        @Suppress("DEPRECATION")
        assertEquals("PCODE", context.getData("register.product-descriptor.code"))
        @Suppress("DEPRECATION")
        assertEquals("why it opened", context.getData("register.message"))
        @Suppress("DEPRECATION")
        assertNull(context.getData("anything.else"))
        val noMessage = method.invoke(CheckLicense, "PCODE", null) as DataContext
        @Suppress("DEPRECATION")
        assertNull(noMessage.getData("register.message"))
    }
}
