package dev.arc.launcher.robo

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import dev.arc.launcher.ui.drawFireworks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.OccasionCalendar
import dev.arc.launcher.data.OccasionSwitcher
import dev.arc.launcher.ui.ArcTestTheme
import dev.arc.launcher.ui.OccasionLayer
import dev.arc.launcher.ui.freshViewModel
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.LocalArc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [26, 36])
class OccasionsTest {
    @get:Rule val compose = createComposeRule()

    private fun switcher(): OccasionSwitcher {
        val sp = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("arc_occasions_test", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        return OccasionSwitcher(sp)
    }

    private val newYear = Accents.indexOfFirst { it.name == "NEW YEAR" }
    private val uae = Accents.indexOfFirst { it.name == "UAE" }

    @Test
    fun asksOnTheDayThenRestoresAfter() {
        val s = switcher()
        val eve = LocalDate.of(2026, 12, 31)
        val ask = s.check(eve, currentTheme = 3) as OccasionSwitcher.Action.Ask
        assertEquals(newYear, s.accept(ask, currentTheme = 3))
        // Still New Year on Jan 1: nothing to do.
        assertEquals(OccasionSwitcher.Action.None, s.check(LocalDate.of(2027, 1, 1), newYear))
        // Jan 2: back to the theme they had (AMBER, index 3).
        assertEquals(OccasionSwitcher.Action.Restore(3), s.check(LocalDate.of(2027, 1, 2), newYear))
        // And only once.
        assertEquals(OccasionSwitcher.Action.None, s.check(LocalDate.of(2027, 1, 3), 3))
    }

    @Test
    fun notNowSuppressesUntilNextYear() {
        val s = switcher()
        val ask = s.check(LocalDate.of(2026, 12, 2), currentTheme = 0) as OccasionSwitcher.Action.Ask
        assertEquals(uae, ask.window.themeIndex)
        s.decline(ask)
        assertEquals(OccasionSwitcher.Action.None, s.check(LocalDate.of(2026, 12, 2), 0))
        assertTrue(s.check(LocalDate.of(2027, 12, 2), 0) is OccasionSwitcher.Action.Ask)
    }

    @Test
    fun noRestoreIfTheUserChangedThemeThemselves() {
        val s = switcher()
        val ask = s.check(LocalDate.of(2026, 12, 2), currentTheme = 1) as OccasionSwitcher.Action.Ask
        s.accept(ask, currentTheme = 1)
        assertEquals(OccasionSwitcher.Action.None, s.check(LocalDate.of(2026, 12, 3), currentTheme = 7))
    }

    @Test
    fun noPromptWhenAlreadyOnThatTheme() {
        assertEquals(OccasionSwitcher.Action.None, switcher().check(LocalDate.of(2026, 12, 2), currentTheme = uae))
    }

    @Test
    fun celebrationShowsOncePerYear() {
        val s = switcher()
        assertTrue(s.claimCelebration(2027))
        assertFalse(s.claimCelebration(2027))
        assertTrue(s.claimCelebration(2028))
    }

    /**
     * The painters behind every occasion backdrop, swatch and lock art: each flag and the fireworks
     * must draw real pixels. (Full-app rendering with these backdrops runs in IdleFramesTest.)
     */
    @Test
    fun everyFlagAndTheFireworksDraw() {
        val density = androidx.compose.ui.unit.Density(2f)
        for (t in Accents) {
            val occ = t.occasion as? dev.arc.launcher.ui.theme.Occasion.Flag ?: continue
            for ((w, h) in listOf(150 to 100, 120 to 260)) {
                val img = dev.arc.launcher.ui.renderFlagBitmap(occ.code, w, h, withChakra = true, density = density)
                val px = img.asAndroidBitmap()
                val colours = HashSet<Int>()
                for (y in 0 until h step 4) for (x in 0 until w step 4) colours += px.getPixel(x, y)
                assertTrue("${t.name} ${w}x$h drew ${colours.size} colours", colours.size >= 2)
            }
        }
        val img = androidx.compose.ui.graphics.ImageBitmap(360, 640)
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
            density, androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img),
            androidx.compose.ui.geometry.Size(360f, 640f),
        ) {
            drawRect(androidx.compose.ui.graphics.Color.Black)
            drawFireworks(3.7f, 360f, 640f, androidx.compose.ui.graphics.Color(0xFFFFC94D))
        }
        val px = img.asAndroidBitmap()
        var lit = 0
        for (y in 0 until 640 step 2) for (x in 0 until 360 step 2) if (px.getPixel(x, y) != android.graphics.Color.BLACK) lit++
        assertTrue("fireworks drew $lit pixels", lit > 20)
        // New Year + 11 national days (the UK has no single national day).
        assertEquals(12, OccasionCalendar.windows.size)
    }

}
