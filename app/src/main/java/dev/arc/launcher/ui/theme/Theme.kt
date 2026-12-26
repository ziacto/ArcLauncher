package dev.arc.launcher.ui.theme

import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import dev.arc.launcher.data.AppRepository

enum class Element { None, Water, Air, Fire, Ice, Matrix, Occasion }

private val DefaultBg = Color(0xFF05070A)

/** Theme colours. surface/text/textDim/danger default to the dark HUD set; overlay skins override them. */
data class ArcColors(
    val accent: Color,
    val element: Element = Element.None,
    val bg: Color = DefaultBg,
    val surface: Color = Color(0xFF080B10),
    val text: Color = Color(0xFFE6EDF3),
    val textDim: Color = Color(0xFF7D8590),
    val danger: Color = Color(0xFFFF5A5F),
    /** Dial wedge highlight, focus ring and rail marker. Same as [accent] except for occasion themes. */
    val secondary: Color = accent,
    val occasion: Occasion? = null,
    /**
     * Palette-derived tint for liquid glass washes (Glass.kt may use it in place of [accent]). Opaque: the glass
     * applies its own wash alpha. Defaults to [accent], i.e. today's look.
     */
    val glassTint: Color = accent,
    /** Dark (default), Light or AMOLED; see Palettes.kt. Skins and glass can follow it for light surfaces. */
    val mode: PaletteMode = PaletteMode.Dark,
)

/** Seasonal / national themes. Flags use ISO 3166-1 alpha-2 codes. */
sealed interface Occasion {
    data object NewYear : Occasion
    data class Flag(val code: String) : Occasion
}

data class ArcTheme(
    val name: String,
    val accent: Color,
    val element: Element = Element.None,
    val bg: Color = DefaultBg,
    val glyph: String = "",
    val secondary: Color = accent,
    val occasion: Occasion? = null,
)

/**
 * The vector drawn on a theme's swatch in place of its [ArcTheme.glyph] (the glyph string stays as the
 * stable id in backups and the theme builder; it is no longer rendered).
 */
val ArcTheme.icon: ImageVector?
    get() = when (glyph) {
        "💧" -> ArcIcons.WaterDrop
        "🌪" -> ArcIcons.Air
        "🔥" -> ArcIcons.Fire
        "❄" -> ArcIcons.AcUnit
        "⌨" -> ArcIcons.Keyboard
        "◉" -> ArcIcons.Target
        "🎆" -> ArcIcons.Celebration
        else -> null
    }

private fun flag(name: String, code: String, accent: Long, secondary: Long, bg: Long) = ArcTheme(
    name, Color(accent), Element.Occasion, Color(bg), "", Color(secondary), Occasion.Flag(code),
)

val Accents = listOf(
    ArcTheme("CRIMSON", Color(0xFFFF3347)),
    ArcTheme("CYAN", Color(0xFF00E5FF)),
    ArcTheme("ACID", Color(0xFF39FF88)),
    ArcTheme("AMBER", Color(0xFFFFB020)),
    ArcTheme("VIOLET", Color(0xFFB57CFF)),
    ArcTheme("WATER", Color(0xFF29B6F6), Element.Water, Color(0xFF020C16), "💧"),
    ArcTheme("AIR", Color(0xFFB9F6CA), Element.Air, Color(0xFF070D10), "🌪"),
    ArcTheme("FIRE", Color(0xFFFF6A1A), Element.Fire, Color(0xFF110503), "🔥"),
    ArcTheme("ICE", Color(0xFF9BE7FF), Element.Ice, Color(0xFF050C18), "❄"),
    ArcTheme("MATRIX", Color(0xFF00FF66), Element.Matrix, Color(0xFF010802), "⌨"),
    ArcTheme("RED NEO", Color(0xFFFF1744), Element.Matrix, Color(0xFF0A0103), "◉"),
    // Occasions: appended so existing indices (saved prefs, backups) never shift.
    ArcTheme("NEW YEAR", Color(0xFFFFC94D), Element.Occasion, Color(0xFF050A1C), "🎆", Color(0xFFF7E7CE), Occasion.NewYear),
    flag("UAE", "AE", 0xFF00B050, 0xFFFF3B3B, 0xFF040605),
    flag("SAUDI ARABIA", "SA", 0xFF1FBF6A, 0xFFE8F5EC, 0xFF02120A),
    flag("PAKISTAN", "PK", 0xFF22B35E, 0xFFF2F2F2, 0xFF021008),
    flag("INDIA", "IN", 0xFFFF9933, 0xFF2FBF4A, 0xFF040818),
    flag("EGYPT", "EG", 0xFFFF3B47, 0xFFD4AF37, 0xFF060404),
    flag("JORDAN", "JO", 0xFF1FB05A, 0xFFFF3B3B, 0xFF040605),
    flag("PHILIPPINES", "PH", 0xFF4D7CFF, 0xFFFF3B47, 0xFF040818),
    flag("UK", "GB", 0xFFFF3B4E, 0xFFF2F2F2, 0xFF030A1E),
    flag("USA", "US", 0xFFFF4057, 0xFF6F8CFF, 0xFF040A20),
    flag("TÜRKIYE", "TR", 0xFFF4F4F4, 0xFFFF6B6B, 0xFF1A0306),
    flag("GERMANY", "DE", 0xFFFFCE00, 0xFFFF4040, 0xFF050505),
    flag("FRANCE", "FR", 0xFF4D7CFF, 0xFFFF4057, 0xFF040818),
)

/** HUD monospace: bundled JetBrains Mono (see Type.kt). */
val Mono = MonoFamily

val LocalArc = compositionLocalOf { ArcColors(Accents[0].accent) }
val LocalIconStyle = compositionLocalOf { 0 }
/** Unread notification count per NotificationHub.badgeKey (package + user). */
val LocalBadges = compositionLocalOf { emptyMap<String, Int>() }
/** 0..1 shimmer phase for hologram icons; read only in draw lambdas. */
val LocalShimmer = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(0.3f) }
/** Opens the SIGNALS notification feed; provided by ArcApp. */
val LocalOpenSignals = staticCompositionLocalOf<() -> Unit> { {} }
val LocalOpenStyle = staticCompositionLocalOf<() -> Unit> { {} }
val LocalOpenWidgets = staticCompositionLocalOf<() -> Unit> { {} }
/** Opens the lock-screen art preview; provided by ArcApp. */
val LocalOpenLockPreview = staticCompositionLocalOf<() -> Unit> { {} }
val LocalGlass = compositionLocalOf { true }
/**
 * True when the system animator duration scale is 0 (Developer options / Remove animations): ambient
 * motion is off and the one-shot flourishes (skin open fx, typed titles, clock glitch) are skipped.
 */
val LocalReduceMotion = compositionLocalOf { false }
/** Current home layout id (Prefs.layout); overlay skins follow it for Retro (6) and Minimal (7). */
val LocalLayoutId = compositionLocalOf { 0 }
/** True after ~8s without a touch (or while an overlay is open); ambient effects freeze. */
val LocalIdle = staticCompositionLocalOf<State<Boolean>> { mutableStateOf(false) }
/**
 * Shared ambient clock in seconds. It only advances (and only requests frames) while ambient
 * motion is on and the user isn't idle. Read it in draw/layer lambdas, never in composition.
 */
val LocalAmbientTime = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(0f) }

/** Phase 0..1 of a loop of [periodSec] on the shared clock. */
fun State<Float>.phase(periodSec: Float): Float = (value % periodSec) / periodSec
val LocalIconLoader = staticCompositionLocalOf<AppRepository> { error("No icon loader") }
