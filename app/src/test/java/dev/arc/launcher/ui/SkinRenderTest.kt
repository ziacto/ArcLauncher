package dev.arc.launcher.ui

import dev.arc.launcher.data.ai.MUSE_NAME
import android.content.ComponentName
import android.os.Process
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.ui.overlay.SearchOverlay
import dev.arc.launcher.ui.overlay.SettingsScreen
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.LocalAskMuse
import dev.arc.launcher.ui.theme.LocalLayoutId
import dev.arc.launcher.ui.theme.skinFor
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings and Search render in every skin, and search offers "Ask Muse" for questions. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SkinRenderTest(private val case: Case) {
    data class Case(val name: String, val accent: Int, val layout: Int) {
        override fun toString() = name
    }

    @get:Rule val compose = createComposeRule()

    private fun app(label: String) = AppInfo("p.$label/.M#0", label, ComponentName("p.$label", ".M"), Process.myUserHandle(), false)
    private val apps = listOf("Calculator", "Calendar", "Camera", "Chrome").map(::app)

    @Test
    fun settingsRenders() {
        val vm = freshViewModel(layout = case.layout, accent = case.accent)
        compose.setContent {
            ArcTestTheme(vm, case.accent) {
                CompositionLocalProvider(LocalLayoutId provides case.layout) {
                    SettingsScreen(visible = true, vm = vm, onClose = {}, onStock = {})
                }
            }
        }
        val skin = skinFor(Accents[case.accent].accent, Accents[case.accent].element, case.layout)
        compose.onNodeWithText(skin.title("Settings"), useUnmergedTree = true).assertExists()
        // Settings is a lazy list of keyed sections: scroll the INTELLIGENCE section into view first.
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("✦ AI & ${MUSE_NAME.uppercase()}", substring = true))
        compose.onNodeWithText("✦ AI & ${MUSE_NAME.uppercase()}", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun searchRendersAndOffersMuse() {
        val vm = freshViewModel(layout = case.layout, accent = case.accent)
        var asked = ""
        compose.setContent {
            ArcTestTheme(vm, case.accent) {
                CompositionLocalProvider(LocalLayoutId provides case.layout, LocalAskMuse provides { asked = it }) {
                    Box { SearchOverlay(visible = true, apps = apps, autoLaunch = false, onLaunch = { _, _ -> }, onLongPress = {}, onClose = {}) }
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("set alarm 7am")
        compose.waitForIdle()
        val terminal = skinFor(Accents[case.accent].accent, Accents[case.accent].element, case.layout).kind.name == "TERMINAL"
        // Terminal phrases it as a command; every other skin quotes it.
        compose.onNodeWithText(if (terminal) "${MUSE_NAME.lowercase()} --ask" else "Ask $MUSE_NAME:", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        assertEquals("set alarm 7am", asked)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun params() = listOf(
            Case("hud", 0, 0),
            Case("terminal_matrix", 9, 0),
            Case("terminal_red_neo", 10, 0),
            Case("terminal_layout", 1, 4),
            Case("ember", 7, 0),
            Case("frost", 8, 0),
            Case("depth", 5, 0),
            Case("drift", 6, 0),
            Case("retro", 0, 6),
            Case("minimal", 0, 7),
        ).map { arrayOf<Any>(it) }
    }
}
