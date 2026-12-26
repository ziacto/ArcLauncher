package dev.arc.launcher.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.ui.overlay.FlagPicker
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.flagThemeFor
import dev.arc.launcher.ui.theme.flagThemeIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Every country's artwork decodes and draws, the picker searches and applies, and a sample of
 * flag themes is rendered to build/flag-shots for a human look (not a pixel baseline: the art is
 * third-party and re-rasterised by tools/build_flags.py).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class FlagThemesRenderTest {
    @get:Rule val compose = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val shots = File("build/flag-shots").apply { mkdirs() }

    @Before
    fun init() = FlagArt.init(ctx)

    /** Always records (outside the verifyRoborazzi baselines), so the shots are there to look at. */
    private fun save(name: String) =
        compose.onRoot().captureRoboImage(File(shots, "$name.png").path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))

    @Test
    fun everyCountryHasArtworkThatDraws() {
        val density = androidx.compose.ui.unit.Density(2f)
        assertEquals(251, FlagCatalog.codes.size)
        for (code in FlagCatalog.codes) {
            if (FlagCatalog.isRaster(code)) {
                val full = FlagArt.get(code)
                assertNotNull(code, full)
                assertEquals(code, 640, full!!.width)
                assertEquals(code, 160, FlagArt.get(code, thumb = true)!!.width)
            }
            // Through the shared painter, in a flag-shaped and a phone-shaped box.
            for ((w, h) in listOf(120 to 90, 90 to 200)) {
                val px = renderFlagBitmap(code, w, h, withChakra = true, density = density).asAndroidBitmap()
                val colours = HashSet<Int>()
                for (y in 0 until h step 3) for (x in 0 until w step 3) colours += px.getPixel(x, y)
                assertTrue("$code ${w}x$h drew ${colours.size} colours", colours.size >= 2 || FlagCatalog.palette(code).size == 1)
            }
        }
    }

    @Test
    fun pickerSearchesAndApplies() {
        RuntimeEnvironment.setQualifiers("w380dp-h760dp-xhdpi")
        FlagCatalog.codes.forEach { FlagArt.get(it, thumb = true) }
        var selected by mutableIntStateOf(0)
        compose.setContent {
            val t = dev.arc.launcher.data.themeFor(selected)
            CompositionLocalProvider(LocalArc provides ArcColors(t.accent, t.element, t.bg, secondary = t.secondary, occasion = t.occasion)) {
                FlagPicker(selected, onSelect = { selected = it }, onClose = {})
            }
        }
        compose.onNodeWithText("SUGGESTED", substring = true, useUnmergedTree = true).assertExists()
        save("picker")
        compose.onNode(hasSetTextAction()).performTextInput("jap")
        compose.onNodeWithText("Japan").performClick()
        assertEquals(flagThemeIndex("JP"), selected)
        compose.waitForIdle()
        save("picker_search_japan")
    }

    @Test
    fun sampleOfFlagThemes() {
        RuntimeEnvironment.setQualifiers("w960dp-h900dp-mdpi")
        val codes = listOf("BR", "CA", "JP", "KR", "NP", "ZA", "LK", "MX", "CH", "SE", "KE", "AR", "IN", "US", "GB", "EU")
        codes.forEach { FlagArt.get(it); FlagArt.get(it, thumb = true) }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Column {
                for (row in codes.chunked(8)) Row {
                    for (code in row) {
                        val t = flagThemeFor(code)
                        val c = ArcColors(t.accent, t.element, t.bg, secondary = t.secondary, occasion = t.occasion)
                        CompositionLocalProvider(LocalArc provides c) {
                            Box(Modifier.size(120.dp, 440.dp).background(c.bg)) {
                                OccasionLayer(c, ambient = false)
                                Column(Modifier.padding(8.dp)) {
                                    BasicText("12:45", style = TextStyle(color = c.text, fontSize = 26.sp))
                                    HudText(t.name, color = c.accent, size = 9.sp)
                                    HudText("SECONDARY", color = c.secondary, size = 9.sp)
                                    HudText("dim text", color = c.textDim, size = 9.sp)
                                    HudChip("ON", Modifier.padding(top = 6.dp), selected = true) {}
                                    Box(Modifier.padding(top = 8.dp).size(48.dp, 36.dp)) { MiniFlag(code, Modifier.fillMaxSize()) }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        save("flag_themes")
    }

    /** Lock-screen art goes through the same drawFlag painter; a strip of four for a look. */
    @Test
    fun lockArtForRasterFlags() {
        val parts = listOf("BR", "JP", "KE", "NP").map { dev.arc.launcher.data.LockWallpaper.renderThemeArt(flagThemeFor(it), 270, 585) }
        val strip = android.graphics.Bitmap.createBitmap(270 * parts.size, 585, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(strip)
        parts.forEachIndexed { i, b -> canvas.drawBitmap(b, 270f * i, 0f, null) }
        File(shots, "lock_art.png").outputStream().use { strip.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        // The flag fills the lower part: it must not be the plain background there.
        parts.forEachIndexed { i, b -> assertTrue("lock art $i ${Integer.toHexString(b.getPixel(60, 500))}", b.getPixel(60, 500) != b.getPixel(60, 20)) }
    }
}
