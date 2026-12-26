package dev.arc.launcher.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.arc.launcher.ui.FlagCatalog
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Theme indices for countries without a hand-tuned entry in [Accents]: a fixed base plus the code's
 * two letters, so a saved pref or backup keeps meaning the same country whatever the catalogue holds.
 * Far above [dev.arc.launcher.data.CustomThemes.BASE_ID] so the two ranges never meet.
 */
const val FLAG_THEME_BASE = 100_000

/** The prefs index for [code]'s theme: the hand-tuned [Accents] entry when there is one. */
fun flagThemeIndex(code: String): Int {
    val hand = Accents.indexOfFirst { (it.occasion as? Occasion.Flag)?.code == code }
    if (hand >= 0) return hand
    return FLAG_THEME_BASE + (code[0] - 'A') * 26 + (code[1] - 'A')
}

/** The country code behind a theme index (hand-tuned or generated), or null for other themes. */
fun flagCodeOf(index: Int): String? {
    if (index in FLAG_THEME_BASE until FLAG_THEME_BASE + 26 * 26) {
        val n = index - FLAG_THEME_BASE
        return "${'A' + n / 26}${'A' + n % 26}"
    }
    return (Accents.getOrNull(index)?.occasion as? Occasion.Flag)?.code
}

private val generated = ConcurrentHashMap<String, ArcTheme>()

/** [code]'s theme: hand-tuned when it exists, else generated from its flag's palette (memoised). */
fun flagThemeFor(code: String): ArcTheme {
    Accents.firstOrNull { (it.occasion as? Occasion.Flag)?.code == code }?.let { return it }
    val palette = FlagCatalog.palette(code)
    // Don't memoise a fallback made before the catalogue loaded.
    if (palette.isEmpty()) return flagTheme(code, palette, FlagCatalog.name(code))
    return generated.getOrPut(code) { flagTheme(code, palette, FlagCatalog.name(code)) }
}

/** Brightness floor for accent/secondary: ≥ 4.5:1 for dark text on a filled chip, ≥ 3:1 over the flag backdrop. */
private const val MIN_ACCENT_LUMINANCE = .27f

/**
 * Builds a flag theme the way the hand-tuned ones are made: the flag's most prominent vivid colour
 * lifted to a bright accent, a second distinct colour (or white) as the secondary, and a near-black
 * background tinted with the flag's hue. Brightness is raised in HSL so hues keep their identity
 * (navy becomes a vivid blue, not a pastel).
 */
fun flagTheme(code: String, palette: List<Color>, name: String = code): ArcTheme {
    val vivid = palette.filter { chroma(it) >= .28f }
    val hasLight = palette.any { it.luminance() > .7f }
    val accentBase = vivid.firstOrNull() ?: if (hasLight || palette.isEmpty()) Color(0xFFF2F2F2) else palette.first()
    val secondBase = vivid.drop(1).firstOrNull { hueDistance(it, accentBase) > 35f }
        ?: if (hasLight && vivid.isNotEmpty()) Color(0xFFF2F2F2) else null
    val accent = brighten(accentBase)
    val secondary = secondBase?.let(::brighten) ?: brighten(shiftLightness(accentBase, .18f))
    val tint = vivid.firstOrNull() ?: accentBase
    val (h, s, _) = hsl(tint)
    val bg = fromHsl(h, min(s, .75f) * if (vivid.isEmpty()) 0f else 1f, .05f)
    return ArcTheme(name.uppercase(), accent, Element.Occasion, bg, "", secondary, Occasion.Flag(code))
}

private fun chroma(c: Color) = max(c.red, max(c.green, c.blue)) - min(c.red, min(c.green, c.blue))

private fun hueDistance(a: Color, b: Color): Float {
    val d = abs(hsl(a).first - hsl(b).first)
    return min(d, 360f - d)
}

/** Raises HSL lightness until the colour reaches [MIN_ACCENT_LUMINANCE]; already-bright colours are kept. */
private fun brighten(c: Color): Color {
    if (c.luminance() >= MIN_ACCENT_LUMINANCE) return c
    val (h, s, l) = hsl(c)
    var lo = l
    var hi = 1f
    repeat(20) {
        val mid = (lo + hi) / 2f
        if (fromHsl(h, s, mid).luminance() >= MIN_ACCENT_LUMINANCE) hi = mid else lo = mid
    }
    return fromHsl(h, s, hi)
}

private fun shiftLightness(c: Color, by: Float): Color {
    val (h, s, l) = hsl(c)
    return fromHsl(h, s, (l + by).coerceIn(0f, 1f))
}

private fun hsl(c: Color): Triple<Float, Float, Float> {
    val mx = max(c.red, max(c.green, c.blue))
    val mn = min(c.red, min(c.green, c.blue))
    val l = (mx + mn) / 2f
    val d = mx - mn
    if (d == 0f) return Triple(0f, 0f, l)
    val s = d / (1f - abs(2f * l - 1f))
    val h = when (mx) {
        c.red -> 60f * (((c.green - c.blue) / d).mod(6f))
        c.green -> 60f * ((c.blue - c.red) / d + 2f)
        else -> 60f * ((c.red - c.green) / d + 4f)
    }
    return Triple(h, s.coerceIn(0f, 1f), l)
}

private fun fromHsl(h: Float, s: Float, l: Float): Color {
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((h / 60f).mod(2f) - 1f))
    val m = l - c / 2f
    val (r, g, b) = when ((h / 60f).toInt().coerceIn(0, 5)) {
        0 -> Triple(c, x, 0f)
        1 -> Triple(x, c, 0f)
        2 -> Triple(0f, c, x)
        3 -> Triple(0f, x, c)
        4 -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color((r + m).coerceIn(0f, 1f), (g + m).coerceIn(0f, 1f), (b + m).coerceIn(0f, 1f))
}
