package dev.arc.launcher.ui.theme

import android.app.WallpaperManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import dev.arc.launcher.data.PalettePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * Premium colour palettes: curated two-tone accents, each hand-tuned once for dark glass and once for light glass,
 * shown in three modes (Dark, Light, AMOLED), optionally replaced by colours taken from the wallpaper (API 31+).
 *
 * Everything funnels through [resolveArcColors] (pure, unit-tested for contrast) and [rememberArcColors] (ArcApp's
 * single hook, which animates every change). With no palette, Dark mode and no wallpaper match, the result is exactly
 * the theme's own ArcColors, so nothing changes until the user picks something.
 */

enum class PaletteMode(val label: String) { Dark("Dark"), Light("Light"), Amoled("AMOLED") }

/** An accent and the second tone it flows into (arc / rail / dial gradients). */
@Immutable
data class Duo(val accent: Color, val secondary: Color)

@Immutable
data class Palette(
    val name: String,
    /** Spoken by TalkBack, e.g. "Crimson and gold". */
    val spoken: String,
    /** Bright tones for dark glass and AMOLED. */
    val dark: Duo,
    /** Deep tones that read on pale glass (≥ 4.5:1). */
    val light: Duo,
) {
    fun duo(mode: PaletteMode): Duo = if (mode == PaletteMode.Light) light else dark
}

private fun duo(a: Long, s: Long) = Duo(Color(a), Color(s))

/** Append only: the stored pref is an index. */
val Palettes = listOf(
    Palette("CRIMSON", "Crimson and gold", duo(0xFFFF3347, 0xFFFFC857), duo(0xFFC4122F, 0xFF8A5A00)),
    Palette("NEON", "Cyan and magenta", duo(0xFF00E5FF, 0xFFFF4FD8), duo(0xFF00707D, 0xFFB0108A)),
    Palette("EMERALD", "Emerald and lime", duo(0xFF2EE6A0, 0xFFC6FF4A), duo(0xFF00744C, 0xFF4A6B00)),
    Palette("SUNSET", "Sunset orange to pink", duo(0xFFFF7A2F, 0xFFFF4F9A), duo(0xFFAD4109, 0xFFC2185B)),
    Palette("OCEAN", "Ocean teal to blue", duo(0xFF2DE2C8, 0xFF4C9AFF), duo(0xFF007065, 0xFF1F5FD1)),
    Palette("ROYAL", "Royal violet to indigo", duo(0xFFB580FF, 0xFF7B8CFF), duo(0xFF6A2FD6, 0xFF3B47C9)),
    Palette("SILVER", "Mono silver", duo(0xFFE6EAF0, 0xFF9AA6B8), duo(0xFF2B3038, 0xFF56606E)),
    Palette("ROSE GOLD", "Rose gold", duo(0xFFF6B1A8, 0xFFE9C29A), duo(0xFFA8475A, 0xFF86562A)),
    Palette("AURORA", "Aurora green to violet", duo(0xFF5CFFB0, 0xFFA880FF), duo(0xFF00744A, 0xFF6B3FC8)),
)

// --- Mode surfaces ----------------------------------------------------------------------------

private val DarkBase = Color(0xFF05070A)
private val DarkSurface = Color(0xFF080B10)
private val DarkText = Color(0xFFE6EDF3)
/** A touch brighter than the default dim so it keeps ≥ 4.5:1 on tinted glass. */
private val DarkDim = Color(0xFF959EAA)
private val LightBase = Color(0xFFEEF1F5)
private val LightText = Color(0xFF0E1116)
private val LightDim = Color(0xFF4A5261)
private val LightDanger = Color(0xFFB3261E)
private val DarkDanger = Color(0xFFFF5A5F)
private val AmoledSurface = Color(0xFF0A0B0D)
private val AmoledText = Color(0xFFF2F5F8)
private val AmoledDim = Color(0xFF9AA3AE)

/** The strongest wash glass puts over a panel; contrast is checked against it too. */
const val GLASS_WASH_MAX = .18f

/** A glass panel as text sees it: [surface] under the strongest palette wash. */
fun ArcColors.panel(): Color = lerp(surface, glassTint, GLASS_WASH_MAX)

/**
 * The colours for [theme] in [mode] with an optional [palette] or wallpaper colours ([wallpaper] wins).
 * Pure, so every combination can be checked for contrast.
 */
fun resolveArcColors(theme: ArcTheme, palette: Palette?, mode: PaletteMode, wallpaper: Duo? = null): ArcColors {
    val custom = wallpaper?.let { wallpaperDuo(it.accent, it.secondary, mode) } ?: palette?.duo(mode)
    if (custom == null) {
        // The theme's own colours, adapted to the mode.
        return when (mode) {
            PaletteMode.Dark -> ArcColors(theme.accent, theme.element, theme.bg, secondary = theme.secondary, occasion = theme.occasion)
            PaletteMode.Amoled -> {
                val a = ensureContrast(theme.accent, Color.Black, 4.5f)
                val s = ensureContrast(theme.secondary, Color.Black, 3f)
                ArcColors(
                    a, theme.element, Color.Black, AmoledSurface, AmoledText, AmoledDim, DarkDanger,
                    secondary = s, occasion = theme.occasion, glassTint = a, mode = mode,
                )
            }
            PaletteMode.Light -> {
                val bg = lerp(LightBase, theme.accent, .05f)
                val surface = lerp(Color.White, theme.accent, .025f)
                val a = ensureContrast(theme.accent, darkest(bg, surface), 4.5f, lighten = false)
                val s = ensureContrast(theme.secondary, darkest(bg, surface), 3f, lighten = false)
                val tint = lerp(a, s, .35f)
                ArcColors(
                    a, theme.element, bg, surface, LightText, LightDim, LightDanger,
                    secondary = s, occasion = theme.occasion, glassTint = tint, mode = mode,
                )
            }
        }
    }
    val (a, s) = custom
    return readable(when (mode) {
        PaletteMode.Dark -> ArcColors(
            a, Element.None, lerp(DarkBase, s, .035f), lerp(DarkSurface, a, .04f), DarkText, DarkDim, DarkDanger,
            secondary = s, glassTint = lerp(a, s, .35f), mode = mode,
        )
        PaletteMode.Amoled -> ArcColors(
            a, Element.None, Color.Black, AmoledSurface, AmoledText, AmoledDim, DarkDanger,
            secondary = s, glassTint = a, mode = mode,
        )
        PaletteMode.Light -> {
            // Pale glass faintly tinted by the palette's bright second tone.
            val bright = palette?.dark?.secondary ?: s
            ArcColors(
                a, Element.None, lerp(LightBase, bright, .06f), lerp(Color.White, bright, .03f), LightText, LightDim, LightDanger,
                secondary = s, glassTint = lerp(a, s, .35f), mode = mode,
            )
        }
    })
}

/** Belt and braces for bright tints: dim and danger text keep ≥ 4.5:1 on the most tinted glass panel. */
private fun readable(c: ArcColors): ArcColors {
    val p = c.panel()
    fun fix(t: Color) = if (contrast(t, p) >= 4.6f) t else ensureContrast(t, p, 4.6f)
    // The accent is text too (labels, selected states); hand-tuned palettes already pass, wallpaper colours may not.
    val ground = if (c.mode == PaletteMode.Light) darkest(c.bg, c.surface) else if (c.bg.luminance() > c.surface.luminance()) c.bg else c.surface
    val a = ensureContrast(c.accent, ground, 4.5f)
    val s = ensureContrast(c.secondary, ground, 3f)
    return c.copy(accent = a, secondary = s, textDim = fix(c.textDim), danger = fix(c.danger))
}

private fun darkest(a: Color, b: Color) = if (a.luminance() < b.luminance()) a else b

// --- Wallpaper ------------------------------------------------------------------------------

/**
 * Turns raw wallpaper colours into a usable two-tone for [mode]: muddy colours get saturation, lightness is
 * clamped into a band that glows on dark glass (or reads on pale glass), the second tone is pushed away from the
 * first when they're nearly the same hue, and both end up with ≥ 4.5:1 (accent) / 3:1 (secondary) on the mode's
 * background. Greyscale wallpapers stay silver rather than inventing a colour.
 */
fun wallpaperDuo(primary: Color, secondary: Color?, mode: PaletteMode): Duo {
    val p = Hsl.of(primary)
    var s = secondary?.let(Hsl::of)
    val grey = p.s < .10f
    if (s == null || s.s < .10f && !grey || (!grey && hueDistance(p.h, s.h) < 28f)) {
        s = p.copy(h = (p.h + 38f) % 360f, s = max(p.s, .15f))
    }
    fun tune(c: Hsl): Color {
        val sat = when {
            c.s < .10f -> c.s
            else -> c.s.coerceIn(.55f, .92f)
        }
        val light = if (mode == PaletteMode.Light) c.l.coerceIn(.26f, .40f) else c.l.coerceIn(.60f, .76f)
        return Hsl(c.h, sat, light).toColor()
    }
    val bg = if (mode == PaletteMode.Light) LightBase else if (mode == PaletteMode.Amoled) Color.Black else DarkBase
    val light = mode == PaletteMode.Light
    return Duo(
        ensureContrast(tune(p), bg, if (light) 4.9f else 5f, lighten = !light),
        ensureContrast(tune(s), bg, 3.4f, lighten = !light),
    )
}

/** Raw wallpaper colours (primary, secondary) on API 31+, re-read whenever the wallpaper changes; null otherwise. */
@Composable
fun rememberWallpaperColors(enabled: Boolean): Duo? {
    if (Build.VERSION.SDK_INT < 31) return null
    val ctx = LocalContext.current
    var colors by remember { mutableStateOf<Duo?>(null) }
    fun duoOf(w: android.app.WallpaperColors?): Duo? = w?.let {
        val p = Color(it.primaryColor.toArgb())
        Duo(p, (it.secondaryColor ?: it.tertiaryColor)?.let { c -> Color(c.toArgb()) } ?: p)
    }
    LaunchedEffect(enabled) {
        if (!enabled) {
            colors = null
            return@LaunchedEffect
        }
        colors = withContext(Dispatchers.IO) {
            runCatching { duoOf(WallpaperManager.getInstance(ctx).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)) }.getOrNull()
        }
    }
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose { }
        val wm = WallpaperManager.getInstance(ctx)
        val listener = WallpaperManager.OnColorsChangedListener { w, which ->
            if (which and WallpaperManager.FLAG_SYSTEM != 0) duoOf(w)?.let { colors = it }
        }
        runCatching { wm.addOnColorsChangedListener(listener, Handler(Looper.getMainLooper())) }
        onDispose { runCatching { wm.removeOnColorsChangedListener(listener) } }
    }
    return colors
}

// --- The hook ---------------------------------------------------------------------------------

/** Colour changes (palette, mode, theme, wallpaper) cross-fade over ~250 ms. */
private val ColorTween: AnimationSpec<Color> = tween(250, easing = FastOutSlowInEasing)

/**
 * ArcApp's single source of [ArcColors]: the theme, the chosen palette / mode / wallpaper match, animated.
 * Picking a theme in the style sheet ([themeIndex] changes) hands colour back to the theme by clearing the palette
 * and wallpaper match; the mode stays.
 */
@Composable
fun rememberArcColors(theme: ArcTheme, themeIndex: Int): ArcColors {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { PalettePrefs.get(ctx) }
    val paletteIndex by prefs.palette.flow.collectAsState()
    val modeIndex by prefs.mode.flow.collectAsState()
    val matchWp by prefs.matchWallpaper.flow.collectAsState()
    val lastTheme = remember { intArrayOf(themeIndex) }
    LaunchedEffect(themeIndex) {
        if (lastTheme[0] == themeIndex) return@LaunchedEffect
        lastTheme[0] = themeIndex
        prefs.palette.set(-1)
        prefs.matchWallpaper.set(false)
    }
    val wallpaper = rememberWallpaperColors(matchWp)
    val mode = PaletteMode.entries[modeIndex]
    val target = remember(theme, paletteIndex, mode, wallpaper) {
        resolveArcColors(theme, Palettes.getOrNull(paletteIndex), mode, wallpaper)
    }
    return animateArcColors(target)
}

/** Tweens every colour of [target]; the non-colour fields switch at once. */
@Composable
fun animateArcColors(target: ArcColors): ArcColors {
    val accent by animateColorAsState(target.accent, ColorTween, label = "pAccent")
    val secondary by animateColorAsState(target.secondary, ColorTween, label = "pSecondary")
    val bg by animateColorAsState(target.bg, ColorTween, label = "pBg")
    val surface by animateColorAsState(target.surface, ColorTween, label = "pSurface")
    val text by animateColorAsState(target.text, ColorTween, label = "pText")
    val textDim by animateColorAsState(target.textDim, ColorTween, label = "pTextDim")
    val danger by animateColorAsState(target.danger, ColorTween, label = "pDanger")
    val tint by animateColorAsState(target.glassTint, ColorTween, label = "pTint")
    return target.copy(
        accent = accent, secondary = secondary, bg = bg, surface = surface, text = text, textDim = textDim,
        danger = danger, glassTint = tint,
    )
}

// --- Colour maths -----------------------------------------------------------------------------

/**
 * Nudges [fg]'s lightness (darker when [lighten] is false, the default on light backgrounds) until it has at
 * least [ratio] contrast with [bg]. Hue and saturation are kept, so a palette never changes character.
 */
fun ensureContrast(fg: Color, bg: Color, ratio: Float, lighten: Boolean = bg.luminance() < .18f): Color {
    if (contrast(fg, bg) >= ratio) return fg
    val hsl = Hsl.of(fg)
    var l = hsl.l
    repeat(100) {
        l = if (lighten) min(1f, l + .01f) else max(0f, l - .01f)
        val c = hsl.copy(l = l).toColor()
        if (contrast(c, bg) >= ratio) return c
    }
    return if (lighten) Color.White else Color.Black
}

private fun hueDistance(a: Float, b: Float): Float {
    val d = abs(a - b) % 360f
    return if (d > 180f) 360f - d else d
}

/** Minimal HSL (h 0..360, s/l 0..1) in plain Kotlin, so the unit tests need no Android framework. */
internal data class Hsl(val h: Float, val s: Float, val l: Float) {
    fun toColor(): Color = Color.hsl(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))

    companion object {
        fun of(c: Color): Hsl {
            val r = c.red
            val g = c.green
            val b = c.blue
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val l = (mx + mn) / 2f
            if (mx == mn) return Hsl(0f, 0f, l)
            val d = mx - mn
            val s = if (l > .5f) d / (2f - mx - mn) else d / (mx + mn)
            val h = when (mx) {
                r -> ((g - b) / d + if (g < b) 6f else 0f)
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            } * 60f
            return Hsl(h, s, l)
        }
    }
}
