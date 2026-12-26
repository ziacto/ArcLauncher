package dev.arc.launcher.robo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.arc.launcher.data.guard.PrivacyCounters
import dev.arc.launcher.data.guard.PrivacyEvent
import dev.arc.launcher.data.guard.PrivacyLog
import dev.arc.launcher.data.guard.PrivacyReport
import dev.arc.launcher.data.guard.ScamAlert
import dev.arc.launcher.data.guard.ScamGuard
import dev.arc.launcher.data.guard.ScamGuardStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** Privacy counters (per day, capped, expiring), the scam history store and the scam guard check path. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PrivacyLogTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val day = 24L * 60 * 60 * 1000
    private var now = 1_766_664_000_000L // 2025-12-25T12:00Z
    private fun prefs(name: String) = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).also { it.edit().clear().commit() }

    @Before fun setUp() { PrivacyLog.installForTest(null); ScamGuard.installForTest(null) }
    @After fun tearDown() { PrivacyLog.installForTest(null); ScamGuard.installForTest(null) }

    @Test fun countsPerWindowAndExpiry() {
        val c = PrivacyCounters(prefs("t_privacy"), { now }, ZoneOffset.UTC)
        c.record(PrivacyEvent.MIC)
        c.record(PrivacyEvent.MIC)
        c.record(PrivacyEvent.SCREEN_READ, 5)
        now -= 10 * day
        c.record(PrivacyEvent.LOCATION)
        now += 10 * day
        assertEquals(2L, c.total(PrivacyEvent.MIC, 7))
        assertEquals(5L, c.total(PrivacyEvent.SCREEN_READ, 7))
        assertEquals(0L, c.total(PrivacyEvent.LOCATION, 7))
        assertEquals(1L, c.total(PrivacyEvent.LOCATION, 30))
        // 40 days later the old days are pruned on the next write.
        now += 40 * day
        c.record(PrivacyEvent.SCAN)
        assertEquals(0L, c.total(PrivacyEvent.LOCATION, 365))
        assertEquals(0L, c.total(PrivacyEvent.MIC, 365))
        assertEquals(1L, c.total(PrivacyEvent.SCAN, 1))
    }

    @Test fun capAndClear() {
        val sp = prefs("t_privacy2")
        val c = PrivacyCounters(sp, { now }, ZoneOffset.UTC)
        c.record(PrivacyEvent.SCREENSHOT, PrivacyCounters.CAP.toInt() + 50)
        assertEquals(PrivacyCounters.CAP, c.total(PrivacyEvent.SCREENSHOT, 1))
        c.clear()
        assertEquals(0L, c.total(PrivacyEvent.SCREENSHOT, 30))
        // Only numbers are stored.
        c.record(PrivacyEvent.MIC)
        assertTrue(sp.all.values.all { it is String && Regex("""\{("\w+":\d+,?)+\}""").matches(it) })
    }

    @Test fun pendingCountsFlushOnInstall() {
        PrivacyLog.recordScreenRead()
        PrivacyLog.recordScreenRead()
        PrivacyLog.recordScreenshot()
        prefs(PrivacyCounters.FILE)
        val c = PrivacyLog.install(ctx)
        assertEquals(2L, c.total(PrivacyEvent.SCREEN_READ, 1))
        assertEquals(1L, c.total(PrivacyEvent.SCREENSHOT, 1))
    }

    @Test fun scamHistoryCapsExpiresAndMarksSafe() {
        val s = ScamGuardStore(prefs("t_guard"), { now })
        assertFalse(s.enabled.value)
        repeat(ScamGuardStore.MAX_HISTORY + 5) { i -> s.add(ScamAlert(i.toLong(), now - i * 1000L, "p", "App", 80, listOf("r"), senderHash = "h$i")) }
        assertEquals(ScamGuardStore.MAX_HISTORY, s.alerts.value.size)
        s.setStatus(0, ScamAlert.Status.SAFE)
        assertTrue(s.isSafe("h0"))
        assertEquals(ScamAlert.Status.SAFE, s.alerts.value.first { it.id == 0L }.status)
        now += ScamGuardStore.KEEP_MS + day
        s.prune()
        assertTrue(s.alerts.value.isEmpty())
        // A fresh store reads the same (empty, expired) history back.
        assertTrue(ScamGuardStore(ctx.getSharedPreferences("t_guard", Context.MODE_PRIVATE), { now }).alerts.value.isEmpty())
    }

    @Test fun checkRecordsAlertWithoutContent() {
        val sp = prefs("t_guard2")
        ScamGuard.installForTest(ScamGuardStore(sp, { now }))
        prefs(PrivacyCounters.FILE)
        val text = "Emirates Post: Your parcel is on hold due to unpaid customs fee. Pay here: https://bit.ly/3xYzQ"
        val alert = ScamGuard.check(ctx, "com.google.android.apps.messaging", "+971 50 000 0000", text, now)!!
        assertTrue(alert.score >= 60)
        val stored = sp.all.values.joinToString()
        assertFalse("message text must not be stored", "customs fee" in stored || "bit.ly" in stored || "+971" in stored)
        assertNull("harmless messages raise nothing", ScamGuard.check(ctx, "com.whatsapp", "Mum", "Dinner at 8?", now))
        assertEquals(2L, PrivacyLog.totals(ctx, 1)[PrivacyEvent.SCAN])
        assertEquals(1L, PrivacyLog.totals(ctx, 1)[PrivacyEvent.SCAM])
        // Marked safe: the same sender doesn't warn again.
        ScamGuard.markSafe(ctx, alert.id)
        assertNull(ScamGuard.check(ctx, "com.google.android.apps.messaging", "+971 50 000 0000", text, now + 1))
    }

    @Test fun scansOnlyMessagingApps() {
        assertTrue(ScamGuard.shouldScan("com.google.android.apps.messaging", null, ctx.packageName))
        assertTrue(ScamGuard.shouldScan("com.example.chat", android.app.Notification.CATEGORY_MESSAGE, ctx.packageName))
        assertFalse(ScamGuard.shouldScan("com.spotify.music", null, ctx.packageName))
        assertFalse(ScamGuard.shouldScan(ctx.packageName, android.app.Notification.CATEGORY_MESSAGE, ctx.packageName))
    }

    @Test fun aiUseSumsDaysInWindow() {
        val sp = prefs("t_usage")
        sp.edit()
            .putString("d:2025-12-25", """{"f":{"CHAT":{"c":3,"usd":0.02},"AGENT":{"c":2,"usd":0.05}}}""")
            .putString("d:2025-12-20", """{"f":{"CHAT":{"c":4,"usd":0.01}}}""")
            .putString("d:2025-11-30", """{"f":{"CHAT":{"c":9}}}""")
            .putString("m:2025-12", """{"f":{"CHAT":{"c":99}}}""")
            .commit()
        val week = PrivacyReport.aiUse(sp, 7, { now }, ZoneOffset.UTC)
        assertEquals(9L, week.calls)
        assertEquals(0.08, week.usd, 1e-9)
        assertEquals("CHAT", week.byFeature.first().first.let { l -> dev.arc.launcher.data.ai.UsageFeature.entries.first { it.label == l }.name })
        assertEquals(18L, PrivacyReport.aiUse(sp, 30, { now }, ZoneOffset.UTC).calls)
    }
}
