package dev.arc.launcher.unit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import dev.arc.launcher.data.themeFor
import dev.arc.launcher.ui.FLAG_BACKDROP_ALPHA
import dev.arc.launcher.ui.FlagCatalog
import dev.arc.launcher.ui.flagStripeColors
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.FLAG_THEME_BASE
import dev.arc.launcher.ui.theme.Occasion
import dev.arc.launcher.ui.theme.contrast
import dev.arc.launcher.ui.theme.flagCodeOf
import dev.arc.launcher.ui.theme.flagThemeFor
import dev.arc.launcher.ui.theme.flagThemeIndex
import dev.arc.launcher.ui.theme.skinFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/** Every country's flag theme: artwork and palette exist, indices round-trip, and text stays readable. */
class FlagThemesTest {

    companion object {
        private val assets = File("src/main/assets/flags")

        @BeforeClass @JvmStatic
        fun loadCatalog() = FlagCatalog.load(File(assets, "palette.json").readText())
    }

    @Test
    fun catalogueCoversEveryCountry() {
        val codes = FlagCatalog.codes
        // 249 ISO 3166-1 entries plus the EU and Kosovo.
        assertEquals(251, codes.size)
        for (code in FlagCatalog.HandDrawn + listOf("BR", "JP", "CA", "ZA", "NP", "EU", "XK")) assertTrue(code, code in codes)
        for (code in codes) {
            val colours = FlagCatalog.palette(code)
            assertTrue("$code has ${colours.size} colours", colours.size in 1..4)
            val art = File(assets, code.lowercase() + ".webp")
            if (FlagCatalog.isRaster(code)) assertTrue("$code artwork", art.isFile && art.length() > 200)
            else assertTrue("$code is hand-drawn; no raster", !art.exists())
            assertTrue("$code name", FlagCatalog.name(code).isNotBlank() && FlagCatalog.name(code) != code)
        }
        val total = assets.listFiles()!!.sumOf { it.length() }
        assertTrue("flag assets are ${total / 1024} KB", total < 4L * 1024 * 1024)
    }

    @Test
    fun indicesRoundTrip() {
        for (code in FlagCatalog.codes) {
            val i = flagThemeIndex(code)
            assertEquals(code, flagCodeOf(i))
            val theme = themeFor(i)
            assertEquals(code, (theme.occasion as Occasion.Flag).code)
            if (code in FlagCatalog.HandDrawn) assertTrue("$code keeps its hand-tuned theme", i < Accents.size)
            else assertTrue(i >= FLAG_THEME_BASE)
        }
        // Out-of-range or garbage indices fall back instead of crashing.
        assertEquals(Accents[0], themeFor(FLAG_THEME_BASE + 26 * 26 + 5))
    }

    @Test
    fun searchMatchesNamesAndCodes() {
        assertTrue(FlagCatalog.matches("JP", "jap"))
        assertTrue(FlagCatalog.matches("JP", "jp"))
        assertTrue(FlagCatalog.matches("CI", "cote")) // Côte d’Ivoire, accent-insensitive
        assertTrue(FlagCatalog.matches("AX", "aland"))
        assertTrue(!FlagCatalog.matches("JP", "brazil"))
    }

    /** Same checks as SkinContrastTest and OccasionCalendarTest, for every generated theme. */
    @Test
    fun everyCountryThemeIsReadable() {
        val body = ArcColors(Color.White).text
        for (code in FlagCatalog.codes) {
            val t = flagThemeFor(code)
            for (layout in listOf(0, 1, 4, 5, 6, 7)) {
                val s = skinFor(t.accent, t.element, layout, 0, t.occasion)
                val tag = "$code layout $layout (${s.kind})"
                assertTrue("$tag ink", contrast(s.ink, s.panel) >= 4.5f)
                assertTrue("$tag dim", contrast(s.inkDim, s.panel) >= 4.5f)
                assertTrue("$tag raised", contrast(s.ink, s.raised) >= 4.5f)
                assertTrue("$tag onAccent ${contrast(s.onAccent, s.accent)}", contrast(s.onAccent, s.accent) >= 4.5f)
                assertTrue("$tag accent vs panel", contrast(s.accent, s.panel) >= 3f)
            }
            assertTrue("$code body on bg", contrast(body, t.bg) >= 4.5f)
            assertTrue("$code accent on bg", contrast(t.accent, t.bg) >= 4.5f)
            for (stripe in flagStripeColors(code)) {
                val behind = lerp(lerp(t.bg, stripe, FLAG_BACKDROP_ALPHA), t.bg, .10f)
                assertTrue("$code body over $stripe", contrast(body, behind) >= 4.5f)
                assertTrue("$code accent over $stripe", contrast(t.accent, behind) >= 3f)
                assertTrue("$code secondary over $stripe", contrast(t.secondary, behind) >= 3f)
            }
        }
    }

    @Test
    fun generatedThemesKeepTheFlagsIdentity() {
        fun hueOf(c: Color): Float {
            val mx = maxOf(c.red, c.green, c.blue); val mn = minOf(c.red, c.green, c.blue); val d = mx - mn
            return when (mx) { c.red -> 60f * (((c.green - c.blue) / d).mod(6f)); c.green -> 60f * ((c.blue - c.red) / d + 2f); else -> 60f * ((c.red - c.green) / d + 4f) }
        }
        // Brazil: green accent; Japan: red; Sweden: blue (lifted from navy, still blue).
        assertTrue(hueOf(flagThemeFor("BR").accent) in 90f..170f)
        assertTrue(hueOf(flagThemeFor("JP").accent).let { it < 20f || it > 330f })
        assertTrue(hueOf(flagThemeFor("SE").accent) in 190f..250f)
        // Backgrounds stay dark, like the hand-tuned ones.
        for (code in FlagCatalog.codes - FlagCatalog.HandDrawn) assertTrue(code, flagThemeFor(code).bg.let { maxOf(it.red, it.green, it.blue) } < .12f)
    }
}
