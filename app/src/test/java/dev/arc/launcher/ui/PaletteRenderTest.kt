package dev.arc.launcher.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.ui.overlay.PalettePicker
import dev.arc.launcher.ui.theme.PaletteMode
import dev.arc.launcher.ui.theme.Palettes
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.skinPanel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The palette picker works with TalkBack labels, and a human-look set of shots lands in build/palette-shots:
 * the picker, and home in 3 palettes x 3 modes (always recorded, outside the verifyRoborazzi baselines).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class PaletteRenderTest {
    @get:Rule val compose = createComposeRule()

    private val shots = File("build/palette-shots").apply { mkdirs() }

    private fun save(name: String) =
        compose.onRoot().captureRoboImage(File(shots, "$name.png").path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))

    @Test
    fun pickerSelectsPaletteAndMode() {
        RuntimeEnvironment.setQualifiers("w400dp-h560dp-xhdpi")
        val vm = freshViewModel()
        val p = vm.prefs.palettes
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ArcTestTheme(vm) {
                SkinScope {
                    Box(Modifier.fillMaxWidth().skinPanel(currentSkin()).padding(20.dp)) { PalettePicker() }
                }
            }
        }
        compose.mainClock.advanceTimeBy(600)
        save("picker_default")
        compose.onNodeWithContentDescription("Ocean teal to blue palette").performClick()
        compose.onNodeWithContentDescription("Light mode").performClick()
        compose.mainClock.advanceTimeBy(600)
        assertEquals(Palettes.indexOfFirst { it.name == "OCEAN" }, p.palette.value)
        assertEquals(PaletteMode.Light.ordinal, p.mode.value)
        compose.onNodeWithContentDescription("Ocean teal to blue palette").assertIsSelected()
        save("picker_ocean_light")
        compose.onNodeWithContentDescription("Crimson and gold palette").performClick()
        compose.onNodeWithContentDescription("AMOLED mode").performClick()
        compose.mainClock.advanceTimeBy(600)
        save("picker_crimson_amoled")
        compose.onNodeWithContentDescription("Theme colours").performClick()
        compose.mainClock.advanceTimeBy(100)
        assertEquals(-1, p.palette.value)
    }

    @Test
    fun homeInPalettesAndModes() {
        RuntimeEnvironment.setQualifiers("w360dp-h760dp-xhdpi")
        val picks = listOf(-1 to "theme", Palettes.indexOfFirst { it.name == "NEON" } to "neon", Palettes.indexOfFirst { it.name == "ROSE GOLD" } to "rosegold")
        val vm = freshViewModel()
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        for ((index, name) in picks) for (mode in PaletteMode.entries) {
            vm.prefs.palettes.palette.set(index)
            vm.prefs.palettes.mode.set(mode.ordinal)
            compose.mainClock.advanceTimeBy(1500)
            save("home_${name}_${mode.name.lowercase()}")
        }
    }

    /** The style sheet's THEME tab (picker above the swatches) and a full settings page, in each mode with NEON. */
    @Test
    fun sheetAndSettingsInModes() {
        RuntimeEnvironment.setQualifiers("w360dp-h760dp-xhdpi")
        val vm = freshViewModel()
        vm.prefs.palettes.palette.set(Palettes.indexOfFirst { it.name == "NEON" })
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)
        vm.overlay.value = dev.arc.launcher.Overlay.Style
        compose.mainClock.advanceTimeBy(1200)
        compose.onNodeWithText("THEME").performClick()
        for (mode in PaletteMode.entries) {
            vm.prefs.palettes.mode.set(mode.ordinal)
            compose.mainClock.advanceTimeBy(1500)
            save("sheet_theme_${mode.name.lowercase()}")
        }
        vm.overlay.value = dev.arc.launcher.Overlay.Settings
        for (mode in PaletteMode.entries) {
            vm.prefs.palettes.mode.set(mode.ordinal)
            compose.mainClock.advanceTimeBy(1500)
            save("settings_${mode.name.lowercase()}")
        }
    }
}
