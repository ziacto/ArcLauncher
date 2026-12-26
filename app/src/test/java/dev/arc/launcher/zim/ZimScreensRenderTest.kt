package dev.arc.launcher.zim

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.data.zim.ZimLibrary
import dev.arc.launcher.data.zim.ZimSummary
import dev.arc.launcher.ui.ArcTestTheme
import dev.arc.launcher.ui.freshViewModel
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.zim.ZimArticleScreen
import dev.arc.launcher.ui.zim.ZimLibraryScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the offline library and the article reader from ZIM fixtures; PNGs go to src/test/screenshots/zim. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class ZimScreensRenderTest {
    @get:Rule val compose = createComposeRule()

    private val shots = File("src/test/screenshots/zim").apply { mkdirs() }
    private val record = RoborazziOptions(taskType = RoborazziTaskType.Record)
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir = File(ctx.cacheDir, "zimshots").apply { deleteRecursively(); mkdirs() }

    private fun library(): ZimLibrary = ZimLibrary(ctx, "zim_shots_${System.nanoTime()}").also { lib ->
        runBlocking {
            lib.addFile(ZimFixture.newLayout(File(dir, "wikipedia_en_greek.zim"), title = "Wikipedia: Greek letters", lang = "eng"))
            lib.addFile(ZimFixture.oldLayout(File(dir, "old_fr.zim")))
        }
    }

    @Test fun libraryScreen() {
        val lib = library()
        val vm = freshViewModel()
        var opened: Pair<String, String>? = null
        compose.setContent {
            ArcTestTheme(vm, accent = 1) { SkinScope { ZimLibraryScreen(lib, onOpen = { p, path -> opened = p to path }, onClose = {}, scanDownloads = false) } }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Wikipedia: Greek letters").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "library.png").path, roborazziOptions = record)
        compose.onNodeWithText("Wikipedia: Greek letters").performClick()
        compose.waitUntil(5_000) { opened != null }
        assertEquals("C/Alpha", opened!!.second)
    }

    @Test fun librarySearch() {
        val lib = library()
        val vm = freshViewModel()
        compose.setContent {
            ArcTestTheme(vm, accent = 1) { SkinScope { ZimLibraryScreen(lib, onOpen = { _, _ -> }, onClose = {}, initialQuery = "a", scanDownloads = false) } }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Alpha")).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage(File(shots, "library_search.png").path, roborazziOptions = record)
    }

    @Test fun articleScreen() {
        val lib = library()
        val id = lib.packs.value.first().id
        val vm = freshViewModel()
        compose.setContent {
            ArcTestTheme(vm, accent = 9) {
                SkinScope {
                    ZimArticleScreen(
                        lib, id, "C/Alpha", onClose = {}, useWebView = false,
                        summarize = { "Alpha is the first Greek letter and comes before Beta." },
                    )
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("first letter", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("✦ AI SUMMARY").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText(ZimSummary.LABEL, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage(File(shots, "article.png").path, roborazziOptions = record)
        compose.onNodeWithText("⌕ SEARCH").performScrollTo().performClick()
        compose.onNodeWithText("Search titles in Wikipedia: Greek letters").assertExists()
    }
}
