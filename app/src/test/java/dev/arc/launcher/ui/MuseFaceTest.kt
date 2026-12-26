package dev.arc.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.data.ai.MusePhase
import dev.arc.launcher.ui.muse.MuseFace
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.skinFor
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Andy's face in every phase, for every theme and every overlay skin (light ones included), so eye and
 * mouth contrast can be reviewed: `./gradlew recordRoborazziDebug --tests '*MuseFaceTest*'` writes
 * app/src/test/screenshots/muse_face/<case>.png.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class MuseFaceTest(private val case: Case) {
    /** [layout]/[palette] ≥ 0 render inside that overlay skin; otherwise on the bare theme. */
    data class Case(val name: String, val accent: Int, val layout: Int = -1, val palette: Int = 0) {
        override fun toString() = name
    }

    @get:Rule val compose = createComposeRule()

    @Test
    fun rendersEveryPhase() {
        RuntimeEnvironment.setQualifiers("w420dp-h200dp-xhdpi")
        val theme = Accents[case.accent]
        val colors = ArcColors(theme.accent, theme.element, theme.bg, secondary = theme.secondary, occasion = theme.occasion)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalArc provides colors) {
                if (case.layout < 0) Faces()
                else SkinScope(skinFor(theme.accent, theme.element, case.layout, case.palette, theme.occasion)) { Faces() }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onRoot().captureRoboImage("src/test/screenshots/muse_face/${case.name}.png")
    }

    @Composable
    private fun Faces() {
        val c = LocalArc.current
        Column(Modifier.background(c.bg).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MuseFace(MusePhase.Idle, { 0f }, size = 96.dp)
                MuseFace(MusePhase.Listening, { .4f }, size = 96.dp)
                MuseFace(MusePhase.Speaking, { .7f }, size = 96.dp)
                MuseFace(MusePhase.Error, { 0f }, size = 96.dp)
            }
            // The floating orb size, where small eyes get lost first.
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MuseFace(MusePhase.Idle, { 0f }, size = 56.dp)
                MuseFace(MusePhase.Thinking, { 0f }, size = 56.dp)
                MuseFace(MusePhase.Speaking, { .5f }, size = 56.dp)
            }
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun params() = (
            Accents.mapIndexed { i, t -> Case("theme_" + t.name.lowercase().replace(' ', '_').replace("ü", "u"), i) } + listOf(
                Case("skin_terminal_layout", 1, layout = 4),
                Case("skin_retro_sage", 0, layout = 6, palette = 0),
                Case("skin_retro_brown", 0, layout = 6, palette = 1),
                Case("skin_retro_paper", 0, layout = 6, palette = 2),
                Case("skin_minimal", 0, layout = 7),
                Case("skin_drift_air", 6, layout = 0),
                Case("skin_ember_fire", 7, layout = 0),
                Case("skin_frost_ice", 8, layout = 0),
                Case("skin_depth_water", 5, layout = 0),
                Case("skin_matrix", 9, layout = 0),
                Case("skin_new_year", 11, layout = 0),
                Case("skin_turkiye", Accents.indexOfFirst { it.name.startsWith("T") && it.name.endsWith("YE") }, layout = 0),
            )
        ).map { arrayOf<Any>(it) }
    }
}
