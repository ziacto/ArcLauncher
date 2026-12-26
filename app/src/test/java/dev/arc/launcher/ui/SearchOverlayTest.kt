package dev.arc.launcher.ui

import android.content.ComponentName
import android.content.Context
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.ui.overlay.SearchOverlay
import dev.arc.launcher.ui.overlay.recentKeys
import dev.arc.launcher.ui.overlay.searchCount
import dev.arc.launcher.ui.theme.SkinKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SearchOverlayTest {
    @get:Rule val compose = createComposeRule()

    private fun app(label: String) = AppInfo("p.$label/.M#0", label, ComponentName("p.$label", ".M"), Process.myUserHandle(), false)
    private val apps = listOf("Calculator", "Calendar", "Camera", "Chrome", "WhatsApp").map(::app)

    @Test
    fun reopensWithAnEmptyQuery() {
        val vm = freshViewModel()
        var visible by mutableStateOf(true)
        compose.setContent { ArcTestTheme(vm) { SearchOverlay(visible, apps, false, { _, _ -> }, {}, { visible = false }) } }
        compose.onNode(hasSetTextAction()).performTextInput("by by")
        // Close, then reopen before the exit animation has finished: the old text must still be gone.
        compose.mainClock.autoAdvance = false
        visible = false
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        visible = true
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).assertTextEquals("")
    }

    @Test
    fun clearButtonEmptiesTheField() {
        val vm = freshViewModel()
        compose.setContent { ArcTestTheme(vm) { SearchOverlay(true, apps, false, { _, _ -> }, {}, {}) } }
        compose.onNode(hasSetTextAction()).performTextInput("cal")
        compose.onNodeWithText("2 apps", ignoreCase = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNode(hasSetTextAction()).assertTextEquals("")
    }

    @Test
    fun recentAppsShowWhenQueryIsEmpty() {
        val vm = freshViewModel()
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("arc_prefs", Context.MODE_PRIVATE).edit(commit = true) {
            putString("usage", "p.Camera/.M#0\t3\t200\np.Chrome/.M#0\t1\t100")
        }
        compose.setContent { ArcTestTheme(vm) { SearchOverlay(true, apps, false, { _, _ -> }, {}, {}) } }
        compose.onNodeWithText("Recent", substring = true, ignoreCase = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("All apps", substring = true, ignoreCase = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun countsReadPlainly() {
        assertEquals("No matches", searchCount(SkinKind.FROST, "zz", 0, 5))
        assertEquals("3 apps", searchCount(SkinKind.FROST, "c", 3, 5))
        assertEquals("1 app", searchCount(SkinKind.FROST, "c", 1, 5))
        assertEquals("NO MATCHES", searchCount(SkinKind.HUD, "zz", 0, 5))
        assertEquals("0 hits", searchCount(SkinKind.TERMINAL, "zz", 0, 5))
        assertEquals("5 apps", searchCount(SkinKind.FROST, "", 0, 5))
        assertEquals(listOf("b", "a"), recentKeys("a\t1\t10\nb\t2\t20\nbad"))
    }
}
