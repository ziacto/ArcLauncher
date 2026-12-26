package dev.arc.launcher.ui.home

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.ui.ArcTestTheme
import dev.arc.launcher.ui.freshViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/** Plain header copy (TalkBack, next-event label) and the rail skipping letters with no apps. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class HudRailTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun hudTelemetryDescriptionIsPlain() {
        assertEquals(
            "Battery 100 percent, charging. Storage 34 percent used. Wi-Fi",
            telemetryDescription(100, true, 34, "WIFI"),
        )
        assertEquals("Storage 5 percent used. Mobile", telemetryDescription(null, false, 5, "CELL"))
        assertEquals("", telemetryDescription(-1, false, null, null))
    }

    @Test
    fun hudNextEventLabel() {
        Locale.setDefault(Locale.UK)
        val zone = java.time.ZoneId.systemDefault()
        val now = java.time.LocalDateTime.of(2026, 12, 25, 9, 0).atZone(zone).toInstant().toEpochMilli()
        fun at(day: Int, h: Int, m: Int) = java.time.LocalDateTime.of(2026, 12, day, h, m).atZone(zone).toInstant().toEpochMilli()
        assertEquals("10:30 Standup", nextEventLabel(NextEvent("Standup", at(25, 10, 30), at(25, 11, 0)), now, true))
        assertEquals("Tomorrow 09:15 Dentist", nextEventLabel(NextEvent("Dentist", at(26, 9, 15), at(26, 10, 0)), now, true))
        assertEquals("Now: Sync", nextEventLabel(NextEvent("Sync", at(25, 8, 30), at(25, 9, 30)), now, true))
    }

    @Test
    fun railSkipsLettersWithNoApps() {
        val vm = freshViewModel()
        val d = 2.625f
        val geo = ArcGeometry(411 * d, 914 * d, d, 24 * d, 48 * d)
        val picked = mutableListOf<Char>()
        compose.setContent { ArcTestTheme(vm) { AlphabetRail(geo, setOf('A', 'D'), 'A', haptics = false, onLetter = { picked += it }) } }
        val rail = compose.onNodeWithContentDescription("Alphabet index", useUnmergedTree = true)
        // Slider set to B (index 1): snaps to the nearest letter with apps, A.
        rail.performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        assertEquals(listOf('A'), picked)
        rail.performSemanticsAction(SemanticsActions.SetProgress) { it(2.6f) }
        assertTrue("C/D should land on D, got $picked", picked.last() == 'D')
    }
}
