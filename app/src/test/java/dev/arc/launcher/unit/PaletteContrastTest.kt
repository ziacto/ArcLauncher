package dev.arc.launcher.unit

import androidx.compose.ui.graphics.Color
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.Duo
import dev.arc.launcher.ui.theme.Element
import dev.arc.launcher.ui.theme.PaletteMode
import dev.arc.launcher.ui.theme.Palettes
import dev.arc.launcher.ui.theme.contrast
import dev.arc.launcher.ui.theme.panel
import dev.arc.launcher.ui.theme.resolveArcColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Every palette (and every theme) in every mode stays readable: text ≥ 4.5:1 on background, surface and glass panel. */
class PaletteContrastTest {

    private fun check(label: String, c: ArcColors) {
        for ((where, bg) in listOf("bg" to c.bg, "surface" to c.surface, "panel" to c.panel())) {
            assertTrue("$label text on $where ${contrast(c.text, bg)}", contrast(c.text, bg) >= 4.5f)
            assertTrue("$label dim on $where ${contrast(c.textDim, bg)}", contrast(c.textDim, bg) >= 4.5f)
            assertTrue("$label danger on $where ${contrast(c.danger, bg)}", contrast(c.danger, bg) >= 4.5f)
        }
        // Accent is used for labels and selected states; the second tone draws rails and gradients.
        assertTrue("$label accent on bg ${contrast(c.accent, c.bg)}", contrast(c.accent, c.bg) >= 4.5f)
        assertTrue("$label accent on surface ${contrast(c.accent, c.surface)}", contrast(c.accent, c.surface) >= 4.5f)
        assertTrue("$label secondary on bg ${contrast(c.secondary, c.bg)}", contrast(c.secondary, c.bg) >= 3f)
    }

    @Test
    fun everyPaletteInEveryModeMeetsAA() {
        for (p in Palettes) for (m in PaletteMode.entries) {
            check("${p.name}/$m", resolveArcColors(Accents[0], p, m))
        }
    }

    @Test
    fun everyThemeInLightAndAmoledMeetsAA() {
        // Dark is each theme's own, already-shipped look (SkinContrastTest covers its overlays).
        for (t in Accents) for (m in listOf(PaletteMode.Light, PaletteMode.Amoled)) {
            check("${t.name}/$m", resolveArcColors(t, null, m))
        }
    }

    @Test
    fun wallpaperColoursAreClampedToReadable() {
        val rnd = Random(7)
        val samples = List(300) { Color(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat()) } +
            listOf(Color.Black, Color.White, Color(0xFF808080), Color(0xFF6B5B3E), Color(0xFF3A3F2C))
        for (p in samples) for (m in PaletteMode.entries) {
            val s = samples[rnd.nextInt(samples.size)]
            check("wallpaper $p+$s/$m", resolveArcColors(Accents[0], null, m, Duo(p, s)))
        }
    }

    @Test
    fun defaultIsTodaysLook() {
        for (t in Accents) {
            assertEquals(
                ArcColors(t.accent, t.element, t.bg, secondary = t.secondary, occasion = t.occasion),
                resolveArcColors(t, null, PaletteMode.Dark),
            )
        }
        // A default ArcColors keeps secondary = accent and glass tint = accent, so existing skins are unchanged.
        val c = ArcColors(Color.Red)
        assertEquals(c.accent, c.secondary)
        assertEquals(c.accent, c.glassTint)
        assertEquals(PaletteMode.Dark, c.mode)
    }

    @Test
    fun palettesAreTwoToneAndHandOverElement() {
        for (p in Palettes) for (m in PaletteMode.entries) {
            val c = resolveArcColors(Accents[7], p, m) // FIRE: an element theme
            assertEquals(Element.None, c.element)
            assertTrue("${p.name} two tones", c.accent != c.secondary)
        }
        assertEquals(Color.Black, resolveArcColors(Accents[0], Palettes[0], PaletteMode.Amoled).bg)
    }
}
