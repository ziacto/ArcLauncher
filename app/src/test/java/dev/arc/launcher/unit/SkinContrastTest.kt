package dev.arc.launcher.unit

import dev.arc.launcher.ui.overlay.looksLikeAsk
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.PaletteMode
import dev.arc.launcher.ui.theme.Palettes
import dev.arc.launcher.ui.theme.SkinKind
import dev.arc.launcher.ui.theme.resolveArcColors
import dev.arc.launcher.ui.theme.contrast
import dev.arc.launcher.ui.theme.skinFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every overlay skin must stay readable: WCAG AA for body text, and selected chips that stand out. */
class SkinContrastTest {

    /** Every theme on every layout that changes the skin, plus each Retro palette. */
    private val skins = Accents.flatMap { t -> listOf(0, 1, 4, 5, 6, 7).map { layout -> skinFor(t.accent, t.element, layout, 0, t.occasion) } } +
        (0..2).map { skinFor(Accents[0].accent, Accents[0].element, 6, it) } +
        // Light and AMOLED rebuild the dark skins: every theme and palette, resolved the way ArcApp does.
        listOf(PaletteMode.Light, PaletteMode.Amoled).flatMap { mode ->
            (Accents.map { resolveArcColors(it, null, mode) to it } + Palettes.map { resolveArcColors(Accents[0], it, mode) to Accents[0] })
                .flatMap { (c, t) -> listOf(0, 4, 5).map { layout -> skinFor(c.accent, c.element, layout, 0, t.occasion, mode, c.glassTint) } }
        }

    @Test
    fun bodyTextMeetsAA() {
        for (s in skins) {
            assertTrue("${s.kind} ink ${contrast(s.ink, s.panel)}", contrast(s.ink, s.panel) >= 4.5f)
            assertTrue("${s.kind} dim ${contrast(s.inkDim, s.panel)}", contrast(s.inkDim, s.panel) >= 4.5f)
            assertTrue("${s.kind} ink on raised ${contrast(s.ink, s.raised)}", contrast(s.ink, s.raised) >= 4.5f)
            // Destructive labels (UNINSTALL, errors) are text too.
            assertTrue("${s.kind} danger ${contrast(s.danger, s.panel)}", contrast(s.danger, s.panel) >= 4.5f)
        }
    }

    @Test
    fun selectedChipsAreReadableAndDistinct() {
        for (s in skins) {
            // Text on a selected (accent-filled) chip.
            assertTrue("${s.kind} onAccent ${contrast(s.onAccent, s.accent)}", contrast(s.onAccent, s.accent) >= 4.5f)
            // The filled chip itself must stand out from the panel (WCAG non-text contrast).
            assertTrue("${s.kind} accent vs panel ${contrast(s.accent, s.panel)}", contrast(s.accent, s.panel) >= 3f)
        }
    }

    @Test
    fun skinFollowsElementAndLayout() {
        fun kind(accent: Int, layout: Int = 0) = skinFor(Accents[accent].accent, Accents[accent].element, layout).kind
        assertEquals(SkinKind.HUD, kind(0))
        assertEquals(SkinKind.DEPTH, kind(5))
        assertEquals(SkinKind.DRIFT, kind(6))
        assertEquals(SkinKind.EMBER, kind(7))
        assertEquals(SkinKind.FROST, kind(8))
        assertEquals(SkinKind.TERMINAL, kind(9))
        assertEquals(SkinKind.TERMINAL, kind(10))
        assertEquals(SkinKind.TERMINAL, kind(0, layout = 4))
        assertEquals(SkinKind.RETRO, kind(7, layout = 6))
        assertEquals(SkinKind.MINIMAL, kind(9, layout = 7))
    }

    @Test
    fun modesRebuildPanelsButAirRetroMinimalKeepTheirLook() {
        val t = Accents[0]
        val light = skinFor(t.accent, t.element, 0, mode = PaletteMode.Light)
        val amoled = skinFor(t.accent, t.element, 0, mode = PaletteMode.Amoled)
        assertTrue("light panel is pale", contrast(light.panel, androidx.compose.ui.graphics.Color.White) < 1.15f)
        assertEquals(androidx.compose.ui.graphics.Color.Black, amoled.panel)
        for (layout in listOf(6, 7)) {
            assertEquals(skinFor(t.accent, t.element, layout), skinFor(t.accent, t.element, layout, mode = PaletteMode.Light))
        }
        val air = Accents.first { it.name == "AIR" }
        assertEquals(skinFor(air.accent, air.element, 0).panel, skinFor(air.accent, air.element, 0, mode = PaletteMode.Amoled).panel)
    }
}

class AskMuseDetectionTest {
    @Test
    fun questionsAndCommandsGoToMuse() {
        val ask = { q: String, hit: Boolean -> looksLikeAsk(q, hit) }
        assertTrue(ask("set alarm 7am", true))
        assertTrue(ask("what's the weather?", true))
        assertTrue(ask("how far is dubai", false))
        assertTrue(ask("xyzzy", false)) // nothing installed matches
        assertTrue(!ask("chrome", true))
        assertTrue(!ask("cal", true))
        assertTrue(!ask("  ", false))
        assertTrue(!ask("ab", false))
    }
}
