package dev.gaphunter.ansiblecompanion.review

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.Notifications
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The rating prompt: once, at the fifth successful Vault operation, never again after an answer. */
class ReviewPromptTest : BasePlatformTestCase() {
    private val countKey = "dev.gaphunter.ansiblecompanion.review.hitCount"
    private val answeredKey = "dev.gaphunter.ansiblecompanion.review.answered"
    private val shown = mutableListOf<Notification>()
    private var savedCount: String? = null
    private var savedAnswered: String? = null

    override fun setUp() {
        super.setUp()
        val p = PropertiesComponent.getInstance()
        savedCount = p.getValue(countKey)
        savedAnswered = p.getValue(answeredKey)
        p.unsetValue(countKey)
        p.unsetValue(answeredKey)
        project.messageBus.connect(testRootDisposable)
            .subscribe(Notifications.TOPIC, object : Notifications {
                override fun notify(notification: Notification) {
                    if (notification.groupId == "Ansible Companion") shown += notification
                }
            })
    }

    override fun tearDown() {
        try {
            val p = PropertiesComponent.getInstance()
            p.setValue(countKey, savedCount)
            p.setValue(answeredKey, savedAnswered)
        } finally {
            super.tearDown()
        }
    }

    private fun hits(n: Int) = repeat(n) { ReviewPrompt.recordHit(project) }

    fun `test nothing before the fifth operation`() {
        hits(4)
        assertEquals(0, shown.size)
        assertEquals(4, PropertiesComponent.getInstance().getInt(countKey, 0))
    }

    fun `test exactly one prompt at the fifth and none after`() {
        hits(5)
        assertEquals(1, shown.size)
        hits(20)
        assertEquals("an ignored prompt doesn't come back", 1, shown.size)
    }

    fun `test the prompt reads in the public voice and links this plugin's reviews`() {
        hits(5)
        val n = shown.single()
        val text = n.title + " " + n.content
        assertFalse(text, Regex("""\b(we|our|us)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text))
        assertFalse("long or en dash", text.contains(Char(0x2014)) || text.contains(Char(0x2013)))
        assertEquals(listOf("Rate on Marketplace", "Don't ask again"), n.actions.map { it.templatePresentation.text })
        val url = ReviewPrompt::class.java.getDeclaredField("MARKETPLACE_URL").apply { isAccessible = true }.get(null) as String
        assertEquals("https://plugins.jetbrains.com/plugin/33082-ansible-companion/reviews", url)
    }

    fun `test don't ask again stops counting for good`() {
        hits(5)
        val dontAsk = shown.single().actions.single { it.templatePresentation.text == "Don't ask again" } as NotificationAction
        dontAsk.actionPerformed(TestActionEvent.createTestEvent(), shown.single())
        assertTrue(PropertiesComponent.getInstance().getBoolean(answeredKey))
        val countAfter = PropertiesComponent.getInstance().getInt(countKey, 0)
        hits(10)
        assertEquals(1, shown.size)
        assertEquals("answered: no more counting", countAfter, PropertiesComponent.getInstance().getInt(countKey, 0))
    }

    fun `test a count left over from an earlier run continues, it doesn't restart`() {
        PropertiesComponent.getInstance().setValue(countKey, 3, 0)
        hits(2)
        assertEquals(1, shown.size)
    }

    fun `test an already answered install is never asked`() {
        PropertiesComponent.getInstance().setValue(answeredKey, true)
        hits(10)
        assertEquals(0, shown.size)
    }

    fun `test no project at the fifth operation doesn't break`() {
        repeat(5) { ReviewPrompt.recordHit(null) }
        assertEquals(5, PropertiesComponent.getInstance().getInt(countKey, 0))
    }

    /** "Safe to call on any thread", says the code: ten operations finishing at once still ask once. */
    fun `test ten threads at once still show exactly one prompt`() {
        // A race shows up only sometimes: twenty rounds make a lost count or a second prompt near certain.
        repeat(20) { round ->
            shown.clear()
            PropertiesComponent.getInstance().setValue(countKey, 0, 0)
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(10)
            try {
                repeat(10) { pool.submit { start.await(); ReviewPrompt.recordHit(project) } }
                start.countDown()
                pool.shutdown()
                assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
            } finally {
                pool.shutdownNow()
            }
            UIUtil.dispatchAllInvocationEvents()
            assertEquals("round $round: count", 10, PropertiesComponent.getInstance().getInt(countKey, 0))
            assertEquals("round $round: prompts", 1, shown.size)
        }
    }
}
