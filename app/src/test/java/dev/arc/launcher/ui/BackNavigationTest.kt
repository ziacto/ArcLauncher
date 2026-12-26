package dev.arc.launcher.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.arc.launcher.ArcMode
import dev.arc.launcher.Overlay
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** BACK peels one layer at a time (AI & Andy back to Settings, then home; Contacts back to Favorites), then does nothing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class BackNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(800)
    }

    @Test fun backClosesOverlaysOneStepAtATime() {
        val vm = freshViewModel()
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)

        // Search: BACK closes it.
        compose.runOnUiThread { vm.overlay.value = Overlay.Search }
        compose.mainClock.advanceTimeBy(800)
        back()
        assertEquals(Overlay.None, vm.overlay.value)

        // Contacts mode: BACK returns to Favorites; another BACK on home does nothing.
        compose.runOnUiThread { vm.setMode(ArcMode.Contacts) }
        compose.mainClock.advanceTimeBy(800)
        back()
        assertEquals(ArcMode.Favorites, vm.mode.value)
        back()
        assertEquals(ArcMode.Favorites, vm.mode.value)
        assertEquals(Overlay.None, vm.overlay.value)

        // Settings and AI & Andy (opened on its own): BACK closes each.
        compose.runOnUiThread { vm.overlay.value = Overlay.Settings }
        compose.mainClock.advanceTimeBy(800)
        back()
        assertEquals(Overlay.None, vm.overlay.value)
        compose.runOnUiThread { vm.overlay.value = Overlay.Ai }
        compose.mainClock.advanceTimeBy(800)
        back()
        assertEquals(Overlay.None, vm.overlay.value)
    }
}
