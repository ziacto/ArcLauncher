package dev.arc.launcher.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.data.ArcStyleIds
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.AppRepository
import kotlinx.coroutines.flow.MutableStateFlow
import dev.arc.launcher.ui.learn.LearnNav
import dev.arc.launcher.ui.learn.LearnTab
import dev.arc.launcher.ui.zim.ZimNav
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every page on a 1080×2400-class phone (411×914dp), across skins, written to build/audit-shots for a human
 * look at margins, safe areas and the glass material. No baselines: it only fails if a page crashes.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class PageAuditShotsTest(private val page: Page) {

    class Page(
        val name: String,
        val layout: Int = 0,
        val accent: Int = 0,
        val overlay: Overlay = Overlay.None,
        val onboarded: Boolean = true,
        val setup: (MainViewModel) -> Unit = {},
    ) {
        override fun toString() = name
    }

    @get:Rule val compose = createComposeRule()

    @After
    fun closeHosts() {
        LearnNav.open.value = false
        ZimNav.open.value = false
    }

    @Test
    fun capture() {
        RuntimeEnvironment.setQualifiers("w411dp-h914dp-xxhdpi")
        val vm = freshViewModel(page.onboarded, page.layout, page.accent)
        // Robolectric has no installed apps: give the arc, rail and search something to show.
        val fake = listOf("Camera", "Careem", "Clock", "Compass", "DeviceZ", "Facebook", "File Manager", "Files", "Find Hub", "FM",
            "Game Space", "Gmail", "Maps", "Messages", "Phone", "Photos", "Settings", "Telegram", "Threads", "TikTok", "Waze", "YouTube")
            .mapIndexed { i, n ->
                AppInfo("app$i", n, android.content.ComponentName("com.example.app$i", "Main"), android.os.Process.myUserHandle(), false)
            }
        @Suppress("UNCHECKED_CAST")
        (AppRepository::class.java.getDeclaredField("_apps").apply { isAccessible = true }.get(vm.repo) as MutableStateFlow<List<AppInfo>>).value = fake
        page.setup(vm)
        vm.overlay.value = page.overlay
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)
        compose.onRoot().captureRoboImage("build/audit-shots/${page.name}.png")
    }

    companion object {
        private val pages = listOf(
            Page("home_arc"),
            Page("home_tight", setup = { it.prefs.arcSweep.set(ArcStyleIds.SWEEP_TIGHT) }),
            Page("home_wide", setup = { it.prefs.arcSweep.set(ArcStyleIds.SWEEP_WIDE) }),
            Page("home_left", setup = { it.prefs.arcLeftHanded.set(true) }),
            Page("home_comfortable_tight_nolabels", setup = {
                it.prefs.setArcDensity(ArcStyleIds.DENSITY_COMFORTABLE); it.prefs.arcSweep.set(ArcStyleIds.SWEEP_TIGHT); it.prefs.showLabels.set(false)
            }),
            Page("home_simple", layout = 7),
            Page("style_crimson", overlay = Overlay.Style),
            Page("style_water", accent = 5, overlay = Overlay.Style),
            Page("style_air", accent = 6, overlay = Overlay.Style),
            Page("style_retro", layout = 6, overlay = Overlay.Style),
            Page("settings_crimson", overlay = Overlay.Settings),
            Page("settings_air", accent = 6, overlay = Overlay.Settings),
            Page("search", overlay = Overlay.Search),
            Page("signals", overlay = Overlay.Notifications),
            Page("exit", overlay = Overlay.Exit),
            Page("widgets", overlay = Overlay.Widgets),
            Page("muse", overlay = Overlay.Muse),
            Page("muse_ice", accent = 8, overlay = Overlay.Muse),
            Page("ai_settings", overlay = Overlay.Ai),
            Page("onboarding", onboarded = false),
            Page("onboarding_air", accent = 6, onboarded = false),
            Page("learn_today", setup = { LearnNav.open(LearnTab.TODAY) }),
            Page("learn_sources", setup = { LearnNav.open(LearnTab.SOURCES) }),
            Page("zim_library", setup = { ZimNav.show() }),
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun params() = pages.map { arrayOf<Any>(it) }
    }
}
