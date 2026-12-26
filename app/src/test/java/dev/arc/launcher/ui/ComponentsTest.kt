package dev.arc.launcher.ui

import android.content.ComponentName
import android.os.Process
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.ui.home.AlphabetRail
import dev.arc.launcher.ui.home.ArcGeometry
import dev.arc.launcher.ui.overlay.IconStyleChips
import dev.arc.launcher.ui.overlay.Onboarding
import dev.arc.launcher.ui.overlay.LayoutPicker
import dev.arc.launcher.ui.overlay.MORE_LAYOUTS
import dev.arc.launcher.ui.overlay.findLayout
import dev.arc.launcher.ui.overlay.SearchOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [26, 36])
class ComponentsTest {
    @get:Rule val compose = createComposeRule()

    private fun app(label: String) = AppInfo("p.$label/.M#0", label, ComponentName("p.$label", ".M"), Process.myUserHandle(), false)
    private val apps = listOf("Calculator", "Calendar", "Camera", "Chrome", "WhatsApp").map(::app)

    @Test
    fun onboardingNextBackSkip() {
        val vm = freshViewModel(onboarded = false)
        var done = 0
        var layout = -1
        compose.setContent {
            ArcTestTheme(vm) {
                Onboarding(
                    visible = true, layout = 0, accent = 0, isDefaultHome = false,
                    onLayout = { layout = it }, onAccent = {}, iconStyle = 0, onIconStyle = {},
                    onGrantNotifications = {}, onMakeDefault = {}, onDone = { done++ },
                )
            }
        }
        compose.onNodeWithText("Choose your interface").assertIsDisplayed()
        // Two primary layouts up front; the rest wait behind the experimental fold.
        compose.onNodeWithText("ARC + RAIL").assertIsDisplayed()
        compose.onNodeWithText("SIMPLE").assertIsDisplayed()
        compose.onNodeWithText("TERMINAL").assertDoesNotExist()
        compose.onNodeWithText(MORE_LAYOUTS).performClick()
        compose.onNodeWithText("TERMINAL").performScrollTo().performClick()
        assertEquals(4, layout)
        compose.onNodeWithText("NEXT ›").performClick()
        compose.onNodeWithText("Pick a theme").assertIsDisplayed()
        compose.onNodeWithText("‹ BACK").performClick()
        compose.onNodeWithText("Choose your interface").assertIsDisplayed()
        compose.onNodeWithText("SKIP").performClick()
        assertEquals(1, done)
    }

    @Test
    fun searchFiltersAndEnterLaunchesBestMatch() {
        val vm = freshViewModel()
        var launched: AppInfo? = null
        compose.setContent {
            ArcTestTheme(vm) {
                SearchOverlay(visible = true, apps = apps, autoLaunch = false, onLaunch = { a, _ -> launched = a }, onLongPress = {}, onClose = {})
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("cam")
        compose.onNodeWithText("Camera", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performImeAction()
        assertEquals("Camera", launched?.label)
    }

    @Test
    fun searchAutoLaunchFiresOnceForSingleMatch() {
        val vm = freshViewModel()
        val launched = mutableListOf<String>()
        compose.setContent {
            ArcTestTheme(vm) {
                SearchOverlay(visible = true, apps = apps, autoLaunch = true, onLaunch = { a, _ -> launched += a.label }, onLongPress = {}, onClose = {})
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("whats")
        compose.waitForIdle()
        assertEquals(listOf("WhatsApp"), launched)
    }

    @Test
    fun iconStyleChipsReportSelection() {
        val vm = freshViewModel()
        var picked = -1
        compose.setContent { ArcTestTheme(vm) { IconStyleChips(0) { picked = it } } }
        compose.onNodeWithText("HOLOGRAM", substring = true).performClick()
        assertTrue("hologram chip should select a non-default style", picked > 0)
    }

    @Test
    fun hudChipClicks() {
        val vm = freshViewModel()
        var clicks = 0
        compose.setContent { ArcTestTheme(vm) { HudChip("GO") { clicks++ } } }
        compose.onNodeWithText("GO").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun alphabetRailIsAccessible() {
        val vm = freshViewModel()
        val d = 2.625f
        val geo = ArcGeometry(411 * d, 914 * d, d, 24 * d, 48 * d)
        compose.setContent { ArcTestTheme(vm) { AlphabetRail(geo, setOf('A', 'C'), null, haptics = false, onLetter = {}) } }
        compose.onNodeWithContentDescription("Alphabet index", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun layoutPickerShowsTwoPrimariesAndFoldsTheRest() {
        val vm = freshViewModel()
        var picked = -1
        compose.setContent { ArcTestTheme(vm) { androidx.compose.foundation.layout.Column { LayoutPicker(0) { picked = it } } } }
        compose.onNodeWithText("◐ ARC + RAIL").assertIsDisplayed()
        compose.onNodeWithText("⁘ SIMPLE").performClick()
        assertEquals("SIMPLE keeps Dot Matrix's id", 7, picked)
        listOf("BUBBLE CLOUD", "TERMINAL", "ORBIT", "RETRO DECK").forEach { compose.onNodeWithText(it, substring = true).assertDoesNotExist() }
        compose.onNodeWithText(MORE_LAYOUTS).performClick()
        compose.onNodeWithText("▦ RETRO DECK").performClick()
        assertEquals(6, picked)
    }

    @Test
    fun experimentalLayoutInUseStartsUnfolded() {
        val vm = freshViewModel()
        compose.setContent { ArcTestTheme(vm) { androidx.compose.foundation.layout.Column { LayoutPicker(5) {} } } }
        compose.onNodeWithText("◎ ORBIT").assertIsDisplayed()
    }

    @Test
    fun oldLayoutNamesStillResolve() {
        assertEquals(7, findLayout("dot matrix")?.id)
        assertEquals(7, findLayout("Simple")?.id)
        assertEquals(0, findLayout("arc")?.id)
        assertEquals(1, findLayout("bubble")?.id)
    }
}
