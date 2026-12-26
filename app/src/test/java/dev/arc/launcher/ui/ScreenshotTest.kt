package dev.arc.launcher.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.data.ArcStyleIds
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Whole-app screenshots across device classes. Baselines live in app/src/test/screenshots;
 * `./gradlew :app:verifyRoborazziDebug` fails on visual regressions.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ScreenshotTest(private val device: Device, private val screen: Screen) {

    class Device(val name: String, val qualifiers: String, val fontScale: Float = 1f) {
        override fun toString() = name
    }

    class Screen(
        val name: String,
        val onboarded: Boolean = true,
        val layout: Int = 0,
        val accent: Int = 0,
        val overlay: Overlay = Overlay.None,
        /** Extra prefs applied after the fresh view model is built (e.g. ARC STYLE picks). */
        val setup: (MainViewModel) -> Unit = {},
    ) {
        override fun toString() = name
    }

    @get:Rule val compose = createComposeRule()

    // The live clock/date are part of every home screen; 2% of pixels covers a changed minute
    // (the large clock on a small phone exceeds 1%) while still catching real layout regressions
    // (a moved panel changes far more).
    private val options get() = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.02f))

    @Test
    fun capture() {
        RuntimeEnvironment.setQualifiers(device.qualifiers)
        RuntimeEnvironment.setFontScale(device.fontScale)
        val vm = freshViewModel(screen.onboarded, screen.layout, screen.accent)
        screen.setup(vm)
        vm.overlay.value = screen.overlay
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)
        compose.onRoot().captureRoboImage("src/test/screenshots/${device.name}/${screen.name}.png", roborazziOptions = options)
    }

    companion object {

        private val devices = listOf(
            Device("small_phone", "w360dp-h640dp-xhdpi"),
            Device("tall_phone", "w412dp-h915dp-xxhdpi"),
            Device("tablet", "w800dp-h1280dp-xhdpi"),
            Device("landscape_phone", "w915dp-h412dp-land-xxhdpi"),
            Device("font_1_3", "w412dp-h915dp-xxhdpi", fontScale = 1.3f),
            Device("rtl", "ar-rEG-ldrtl-w412dp-h915dp-xxhdpi"),
        )
        private val screens = listOf(
            Screen("onboarding", onboarded = false),
            Screen("arc", layout = 0),
            Screen("arc_left_hand", layout = 0, setup = { it.prefs.arcLeftHanded.set(true) }),
            Screen("arc_compact", layout = 0, setup = { it.prefs.setArcDensity(ArcStyleIds.DENSITY_COMPACT); it.prefs.arcDialCompact.set(true) }),
            Screen("bubble_water", layout = 1, accent = 5),
            Screen("terminal_matrix", layout = 4, accent = 9),
            Screen("style_sheet", overlay = Overlay.Style),
            Screen("settings", overlay = Overlay.Settings),
            Screen("search", overlay = Overlay.Search),
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}/{1}")
        fun params() = devices.flatMap { d -> screens.map { s -> arrayOf<Any>(d, s) } }
    }
}
