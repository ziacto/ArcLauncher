package dev.arc.launcher.robo

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.Focus
import dev.arc.launcher.data.FocusRules
import dev.arc.launcher.ui.fx.BootTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 36])
class FocusBootTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        Focus.init(ctx)
        Focus.setEnabled(false)
        Focus.setSchedule(false, 9 * 60, 17 * 60, true)
    }

    private fun at(day: Int, hour: Int, minute: Int): Calendar = Calendar.getInstance().apply {
        set(Calendar.DAY_OF_WEEK, day); set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
    }

    @Test
    fun gatesOnlyDistractingAppsWhileFocusIsOn() {
        val key = "com.example.social/.Main#0"
        assertFalse("focus off", Focus.shouldGate(key))
        Focus.setEnabled(true)
        assertFalse("not marked", Focus.shouldGate(key))
        Focus.toggleDistracting(key)
        assertTrue("marked + focus on", Focus.shouldGate(key))
        Focus.toggleDistracting(key)
        assertFalse("unmarked again", Focus.shouldGate(key))
    }

    @Test
    fun scheduleTurnsFocusOnInsideWorkHoursOnly() {
        val key = "com.example.video/.Main#0"
        Focus.toggleDistracting(key)
        Focus.setSchedule(true, 9 * 60, 17 * 60, weekdays = true)
        assertTrue("Mon 09:00 start is inside", Focus.shouldGate(key, at(Calendar.MONDAY, 9, 0)))
        assertTrue("Wed 16:59", Focus.shouldGate(key, at(Calendar.WEDNESDAY, 16, 59)))
        assertFalse("17:00 end is exclusive", Focus.shouldGate(key, at(Calendar.WEDNESDAY, 17, 0)))
        assertFalse("08:59 before start", Focus.shouldGate(key, at(Calendar.MONDAY, 8, 59)))
        assertFalse("Saturday with weekdays-only", Focus.shouldGate(key, at(Calendar.SATURDAY, 10, 0)))
        Focus.toggleDistracting(key)
    }

    @Test
    fun overnightScheduleWrapsPastMidnight() {
        assertTrue(FocusRules.inSchedule(23 * 60, Calendar.MONDAY, 22 * 60, 7 * 60, false))
        assertTrue(FocusRules.inSchedule(6 * 60 + 59, Calendar.TUESDAY, 22 * 60, 7 * 60, false))
        assertFalse(FocusRules.inSchedule(7 * 60, Calendar.TUESDAY, 22 * 60, 7 * 60, false))
        assertFalse(FocusRules.inSchedule(12 * 60, Calendar.TUESDAY, 22 * 60, 7 * 60, false))
    }

    @Test
    fun sessionTimeIsCappedAndFormatted() {
        assertEquals(0L, FocusRules.sessionMs(1000, 500))
        assertEquals(3 * 60 * 60 * 1000L, FocusRules.sessionMs(0, 10 * 60 * 60 * 1000L))
        assertEquals("1h12m", FocusRules.format(72 * 60_000L))
        assertEquals("45m", FocusRules.format(45 * 60_000L))
        assertEquals("0m", FocusRules.format(0))
    }

    @Test
    fun bootPlaysOncePerUnlockAndNeverWithMotionOff() {
        assertTrue(BootTrigger.shouldPlay(pending = true, enabled = true, ambient = true, animatorScale = 1f))
        assertFalse("motion off", BootTrigger.shouldPlay(true, true, ambient = false, animatorScale = 1f))
        assertFalse("system animations off", BootTrigger.shouldPlay(true, true, true, animatorScale = 0f))
        assertFalse("setting off", BootTrigger.shouldPlay(true, enabled = false, ambient = true, animatorScale = 1f))
        assertFalse("nothing pending", BootTrigger.shouldPlay(false, true, true, 1f))

        Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        BootTrigger.markPending()
        assertTrue("first resume after unlock plays", BootTrigger.consume(ctx, enabled = true, ambient = true))
        assertFalse("second resume does not replay", BootTrigger.consume(ctx, enabled = true, ambient = true))

        BootTrigger.markPending()
        assertFalse("motion off skips", BootTrigger.consume(ctx, enabled = true, ambient = false))
        assertFalse("and the unlock is used up", BootTrigger.consume(ctx, enabled = true, ambient = true))
    }
}
