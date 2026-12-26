package dev.arc.launcher.ui.theme

import android.graphics.Paint
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import android.os.Build
import android.view.RoundedCorner
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Immutable
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import android.graphics.Typeface
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.arc.launcher.data.Wellbeing
import dev.arc.launcher.ui.flagStripeColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** The look of overlays (search, settings, sheets, panels) for the current theme and layout. */
enum class SkinKind { HUD, TERMINAL, EMBER, FROST, DEPTH, DRIFT, RETRO, MINIMAL }

data class Skin(
    val kind: SkinKind,
    /** Base panel colour: the reference for every contrast check. */
    val panel: Color,
    /** Panel fill (gradient where the skin has one). */
    val panelBrush: Brush,
    /** Slightly raised surface for cards and inputs. */
    val raised: Color,
    val ink: Color,
    val inkDim: Color,
    val accent: Color,
    /** Text drawn on an [accent] fill (selected chips). */
    val onAccent: Color,
    val border: Color,
    val borderWidth: Dp,
    val sheetShape: Shape,
    val cardShape: Shape,
    val chipShape: Shape,
    val font: FontFamily,
    /** Whether liquid glass applies inside this skin (Retro and Minimal are deliberately flat). */
    val glass: Boolean,
    val divider: Color,
    /** Occasion themes decorate HUD panels (gold confetti for New Year, a flag stripe for countries). */
    val occasion: Occasion? = null,
    /** Destructive actions (uninstall, errors): ≥ 4.5:1 against [panel] on every skin. */
    val danger: Color = DangerOnDark,
    /** The bottom tone of [panelBrush]: what edge fades blend into. */
    val panelEnd: Color = panel,
    /** The palette mode this skin was built for (Light / AMOLED rebuild the dark skins; see [skinFor]). */
    val mode: PaletteMode = PaletteMode.Dark,
    /** Glass wash tint inside this skin (the palette's blend of accent and secondary). */
    val glassTint: Color = accent,
) {
    fun colors(element: Element, secondary: Color = accent): ArcColors =
        ArcColors(
            accent, element, bg = panel, surface = raised, text = ink, textDim = inkDim, danger = danger,
            secondary = secondary, occasion = occasion, glassTint = glassTint, mode = mode,
        )

    /** Section/title text as this skin writes it. */
    fun title(text: String): String = when (kind) {
        SkinKind.HUD -> "// ${text.uppercase()}"
        SkinKind.TERMINAL -> "> ${text.lowercase().replace(' ', '_')}"
        SkinKind.EMBER, SkinKind.RETRO -> text.uppercase()
        SkinKind.FROST, SkinKind.DEPTH, SkinKind.MINIMAL -> titleCase(text)
        SkinKind.DRIFT -> text.lowercase()
    }

    fun section(text: String): String = when (kind) {
        SkinKind.HUD -> "//  ${text.uppercase()}"
        SkinKind.TERMINAL -> "$ ${text.lowercase()}"
        SkinKind.EMBER -> "◆  ${text.uppercase()}"
        SkinKind.FROST -> "❄  ${titleCase(text)}"
        SkinKind.DEPTH -> "≈  ${titleCase(text)}"
        SkinKind.DRIFT -> "~  ${text.lowercase()}"
        SkinKind.RETRO -> "▪ ${text.uppercase()}"
        SkinKind.MINIMAL -> titleCase(text)
    }

    /** Monospace skins track wide like a console; the others read as normal type. */
    val tracking: Float get() = when (kind) {
        SkinKind.HUD, SkinKind.TERMINAL -> 1.5f
        SkinKind.RETRO -> 0.5f
        else -> 0.2f
    }
}

private fun titleCase(text: String) = text.lowercase().split(' ').joinToString(" ") { w ->
    w.replaceFirstChar { it.uppercaseChar() }
}

/** Set by [SkinScope]; null outside overlays so home layouts keep their own look. */
val LocalSkin = compositionLocalOf<Skin?> { null }

private val Black = Color(0xFF000000)
private val White = Color(0xFFFFFFFF)

/** Danger reds: coral on dark panels, Material error red on light paper, deeper on sage, pale on brown. */
private val DangerOnDark = Color(0xFFFF5A5F)
private val DangerOnLight = Color(0xFFB3261E)
private val DangerOnSage = Color(0xFF8C1D18)
private val DangerOnBrown = Color(0xFFFF8A80)

/** Retro palettes, matching the Retro Deck screen (Wellbeing.retroPalette: 0 sage, 1 brown, 2 paper). */
private fun retroSkin(palette: Int): Skin {
    val (paper, ink, dim) = when (palette) {
        1 -> Triple(Color(0xFF2A1B0E), Color(0xFFF2C14E), Color(0xFFD8B26A))
        2 -> Triple(Color(0xFFF4F4EF), Color(0xFF111111), Color(0xFF4A4A45))
        else -> Triple(Color(0xFFC9CFB4), Color(0xFF1E2116), Color(0xFF3B4130))
    }
    val danger = when (palette) {
        1 -> DangerOnBrown
        2 -> DangerOnLight
        else -> DangerOnSage
    }
    return Skin(
        SkinKind.RETRO, paper, Brush.verticalGradient(listOf(paper, paper)), lerp(paper, ink, .06f),
        ink, dim, ink, paper, ink, 2.dp, RectangleShape, RectangleShape, RectangleShape,
        Mono, glass = false, divider = ink.copy(alpha = .35f), danger = danger,
    )
}

/**
 * Pure function so it can be unit-tested for contrast. [mode] Light / AMOLED rebuild the dark skins as pale paper or
 * true black (same shapes, fonts and ornaments); Air, Retro and Minimal keep their own look in every mode. [tint] is
 * the palette's glass tint (defaults to [accent], i.e. today's look).
 */
fun skinFor(
    accent: Color,
    element: Element,
    layout: Int,
    retroPalette: Int = 0,
    occasion: Occasion? = null,
    mode: PaletteMode = PaletteMode.Dark,
    tint: Color = accent,
): Skin {
    val base = baseSkin(accent, element, layout, retroPalette, occasion)
    if (base.kind == SkinKind.DRIFT || base.kind == SkinKind.RETRO || base.kind == SkinKind.MINIMAL) return base
    return when (mode) {
        PaletteMode.Dark -> base.copy(glassTint = tint)
        PaletteMode.Light -> lightSkin(base, tint)
        PaletteMode.Amoled -> amoledSkin(base, tint)
    }
}

private val LightInk = Color(0xFF0E1116)
private val LightInkDim = Color(0xFF4A5261)
private val AmoledRaised = Color(0xFF0B0C0E)
private val AmoledInk = Color(0xFFF2F5F8)
private val AmoledInkDim = Color(0xFF9AA3AE)

/** Pale paper faintly tinted by the palette, dark ink, the (already deepened) accent kept ≥ 4.5:1. */
private fun lightSkin(s: Skin, tint: Color): Skin {
    val panel = lerp(White, tint, .03f)
    val end = lerp(Color(0xFFF0F3F7), tint, .05f)
    val accent = ensureContrast(s.accent, end, 4.6f, lighten = false)
    return s.copy(
        panel = panel, panelBrush = Brush.verticalGradient(listOf(panel, end)), panelEnd = end, raised = White,
        ink = LightInk, inkDim = LightInkDim, accent = accent, onAccent = White,
        border = accent.copy(alpha = .42f), divider = LightInk.copy(alpha = .10f), danger = DangerOnLight,
        mode = PaletteMode.Light, glassTint = tint,
    )
}

/** True black panels with crisp accent rims: the OLED look, nothing tinted. */
private fun amoledSkin(s: Skin, tint: Color): Skin {
    val accent = ensureContrast(s.accent, Black, 4.6f)
    return s.copy(
        panel = Black, panelBrush = Brush.verticalGradient(listOf(Black, Black)), panelEnd = Black, raised = AmoledRaised,
        ink = AmoledInk, inkDim = AmoledInkDim, accent = accent, onAccent = Black,
        border = accent.copy(alpha = .62f), divider = Color.White.copy(alpha = .10f), danger = DangerOnDark,
        mode = PaletteMode.Amoled, glassTint = tint,
    )
}

private fun baseSkin(accent: Color, element: Element, layout: Int, retroPalette: Int, occasion: Occasion?): Skin = when {
    layout == 6 -> retroSkin(retroPalette)
    layout == 7 -> Skin(
        SkinKind.MINIMAL, Black, Brush.verticalGradient(listOf(Black, Black)), Color(0xFF121212),
        White, Color(0xFFA6A6A6), White, Black, Color(0xFF2A2A2A), 1.dp,
        Shapes.sheet, Shapes.l, Shapes.pill,
        Sans, glass = false, divider = Color(0xFF222222),
    )
    layout == 4 || element == Element.Matrix -> {
        val panel = Color(0xFF020604).let { if (accent.red > accent.green) Color(0xFF070203) else it }
        Skin(
            SkinKind.TERMINAL, panel, Brush.verticalGradient(listOf(panel, lerp(panel, accent, .05f))),
            lerp(panel, accent, .07f),
            lerp(accent, White, .72f), lerp(accent, White, .38f), accent, panel,
            accent.copy(alpha = .55f), 1.dp, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp),
            RoundedCornerShape(4.dp), RoundedCornerShape(3.dp),
            Mono, glass = false, divider = accent.copy(alpha = .18f), panelEnd = lerp(panel, accent, .05f),
        )
    }
    element == Element.Fire -> {
        val panel = Color(0xFF170805)
        Skin(
            SkinKind.EMBER, panel, Brush.verticalGradient(listOf(Color(0xFF1F0A05), Color(0xFF2E1006))),
            Color(0xFF2A0F07), Color(0xFFFFF1E6), Color(0xFFDDB39C), accent, panel,
            accent.copy(alpha = .45f), 1.dp, Shapes.sheet,
            Shapes.l, Shapes.s,
            Sans, glass = true, divider = accent.copy(alpha = .16f), panelEnd = Color(0xFF2E1006),
        )
    }
    element == Element.Ice -> {
        val panel = Color(0xFF0B1828)
        Skin(
            SkinKind.FROST, panel, Brush.verticalGradient(listOf(Color(0xFF10233A), Color(0xFF0A1524))),
            Color(0xFF14283E), Color(0xFFEAF6FF), Color(0xFFABC6DA), accent, panel,
            White.copy(alpha = .35f), 1.dp, Shapes.sheet,
            Shapes.l, Shapes.pill,
            Sans, glass = true, divider = White.copy(alpha = .12f), panelEnd = Color(0xFF0A1524),
        )
    }
    element == Element.Water -> {
        val panel = Color(0xFF041A2C)
        Skin(
            SkinKind.DEPTH, panel, Brush.verticalGradient(listOf(Color(0xFF06253D), Color(0xFF020F1C))),
            Color(0xFF0A2A44), Color(0xFFE3F4FF), Color(0xFF9EC3DB), accent, panel,
            accent.copy(alpha = .35f), 1.dp, RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
            Shapes.xl, Shapes.m,
            Sans, glass = true, divider = accent.copy(alpha = .14f), panelEnd = Color(0xFF020F1C),
        )
    }
    element == Element.Air -> {
        // Light and airy: dark ink and a deepened accent so the pale mint stays readable.
        val panel = Color(0xFFEAF3EF)
        val deep = lerp(accent, Color(0xFF0B3D2A), .72f)
        Skin(
            SkinKind.DRIFT, panel, Brush.verticalGradient(listOf(Color(0xFFF3F9F6), Color(0xFFDFECE6))),
            Color(0xFFF7FBF9), Color(0xFF0F2019), Color(0xFF44594F), deep, White,
            deep.copy(alpha = .25f), 1.dp, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
            Shapes.xl, Shapes.pill,
            Sans, glass = false, divider = Color(0xFF0F2019).copy(alpha = .08f), danger = DangerOnLight,
        )
    }
    occasion == Occasion.NewYear -> {
        // GALA: a HUD variant in midnight navy with champagne text and gold confetti edges.
        val panel = Color(0xFF070C1E)
        Skin(
            SkinKind.HUD, panel, Brush.verticalGradient(listOf(Color(0xFF0B1330), panel)),
            Color(0xFF0E1734), Color(0xFFF7EBD3), Color(0xFFB9AE96), accent, panel,
            accent.copy(alpha = .55f), 1.dp, CutCornerShape(topStart = 20.dp, topEnd = 20.dp),
            CutCornerShape(topStart = 12.dp, bottomEnd = 12.dp), CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp),
            Mono, glass = true, divider = accent.copy(alpha = .15f), occasion = occasion,
        )
    }
    occasion is Occasion.Flag -> {
        val panel = Color(0xFF080B10)
        Skin(
            SkinKind.HUD, panel, Brush.verticalGradient(listOf(panel, lerp(panel, accent, .05f))),
            Color(0xFF0E131A), Color(0xFFE6EDF3), Color(0xFF8F98A3), accent, panel,
            accent.copy(alpha = .55f), 1.dp, CutCornerShape(topStart = 20.dp, topEnd = 20.dp),
            CutCornerShape(topStart = 12.dp, bottomEnd = 12.dp), CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp),
            Mono, glass = true, divider = accent.copy(alpha = .15f), occasion = occasion,
            panelEnd = lerp(panel, accent, .05f),
        )
    }
    else -> {
        val panel = Color(0xFF080B10)
        Skin(
            SkinKind.HUD, panel, Brush.verticalGradient(listOf(panel, lerp(panel, accent, .04f))),
            Color(0xFF0E131A), Color(0xFFE6EDF3), Color(0xFF8F98A3), accent, panel,
            accent.copy(alpha = .55f), 1.dp, CutCornerShape(topStart = 20.dp, topEnd = 20.dp),
            CutCornerShape(topStart = 12.dp, bottomEnd = 12.dp), CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp),
            Mono, glass = true, divider = accent.copy(alpha = .15f), panelEnd = lerp(panel, accent, .04f),
        )
    }
}

/** The skin in effect here: the scoped one inside overlays, else derived from theme + layout. */
@Composable
fun currentSkin(): Skin {
    LocalSkin.current?.let { return it }
    val c = LocalArc.current
    val layout = LocalLayoutId.current
    val palette by Wellbeing.retroPalette.collectAsState()
    return remember(c.accent, c.element, c.occasion, layout, palette, c.mode, c.glassTint) {
        skinFor(c.accent, c.element, layout, palette.coerceAtLeast(0), c.occasion, c.mode, c.glassTint)
    }
}

/** Runs [content] with the skin's colours, glass and typography, so every HUD component inside follows it. */
@Composable
fun SkinScope(skin: Skin = currentSkin(), content: @Composable () -> Unit) {
    val c = LocalArc.current
    CompositionLocalProvider(
        LocalSkin provides skin,
        LocalArc provides skin.colors(c.element, c.secondary),
        LocalGlass provides (skin.glass && LocalGlass.current),
        content = content,
    )
}

// --- Transitions ------------------------------------------------------------------------------

fun Skin.enter(): EnterTransition = when (kind) {
    SkinKind.HUD -> fadeIn(Motion.fade(Motion.Short)) + slideInVertically(Motion.emphasized(Motion.Medium)) { it / 8 }
    SkinKind.TERMINAL -> fadeIn(Motion.fade(Motion.Short)) + slideInVertically(Motion.emphasized(Motion.Short)) { it / 20 }
    SkinKind.EMBER -> fadeIn(Motion.fade(Motion.Medium)) + slideInVertically(Motion.emphasized(Motion.Long)) { it / 6 }
    SkinKind.FROST -> fadeIn(Motion.fade(Motion.Long)) + scaleIn(Motion.emphasized(Motion.Long), initialScale = .97f)
    SkinKind.DEPTH -> fadeIn(Motion.fade(Motion.Medium)) + scaleIn(Motion.emphasized(Motion.Long), initialScale = .92f)
    SkinKind.DRIFT -> fadeIn(Motion.fade(Motion.Medium)) + slideInHorizontally(Motion.emphasized(Motion.Long)) { it / 8 }
    SkinKind.RETRO -> expandVertically(Motion.emphasized(Motion.Medium))
    SkinKind.MINIMAL -> fadeIn(Motion.fade(Motion.Medium))
}

fun Skin.exit(): ExitTransition = when (kind) {
    SkinKind.HUD -> fadeOut(Motion.exit(Motion.Short)) + slideOutVertically(Motion.exit()) { it / 8 }
    SkinKind.TERMINAL -> fadeOut(Motion.exit(Motion.Short))
    SkinKind.EMBER -> fadeOut(Motion.exit(Motion.Short)) + slideOutVertically(Motion.exit()) { it / 8 }
    SkinKind.FROST -> fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = .98f)
    SkinKind.DEPTH -> fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = .95f)
    SkinKind.DRIFT -> fadeOut(Motion.exit()) + slideOutHorizontally(Motion.exit()) { it / 10 }
    SkinKind.RETRO -> shrinkVertically(Motion.exit(Motion.Short))
    SkinKind.MINIMAL -> fadeOut(Motion.exit(Motion.Short))
}

// --- Surfaces ---------------------------------------------------------------------------------

/** Sheet/card surface: fill, border and the skin's static ornament (drawn once, no animation). */
fun Modifier.skinPanel(skin: Skin, shape: Shape = skin.sheetShape, alpha: Float = 1f): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val stroke = skin.borderWidth.toPx()
    onDrawBehind {
        drawPath(path, skin.panelBrush, alpha = alpha)
        drawPath(path, skin.border, style = Stroke(stroke))
        // Ornaments stay inside the shape (a flag strip or frost crystal never pokes past a rounded/cut corner).
        clipPath(path) { ornament(skin, header = false, brackets = false) }
        if (skin.kind == SkinKind.HUD) cornerAccents(path, skin.accent)
    }
}

/**
 * The skin's identity on top of a glass body: its border (softened, the glass rim does the lighting) and its
 * ornament, without the opaque fill. Pair with liquidGlass so glass sheets still read as this skin.
 */
fun Modifier.skinFrame(skin: Skin, shape: Shape): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val stroke = Stroke(skin.borderWidth.toPx())
    onDrawBehind {
        drawPath(path, skin.border.copy(alpha = skin.border.alpha * .7f), style = stroke)
        clipPath(path) { ornament(skin, header = false, brackets = false) }
        if (skin.kind == SkinKind.HUD) cornerAccents(path, skin.accent)
    }
}

/**
 * HUD corner accents that hug the panel's real outline (chamfer or square), instead of free-floating brackets
 * that would sit across a cut corner: the outline itself is re-stroked brighter inside a small box at each corner.
 */
private fun DrawScope.cornerAccents(path: Path, accent: Color) {
    val (w, h) = size
    val box = minOf(26.dp.toPx(), minOf(w, h) / 3f)
    val s = 1.5.dp.toPx()
    for ((x, y) in listOf(0f to 0f, w - box to 0f, 0f to h - box, w - box to h - box)) {
        clipRect(x, y, x + box, y + box) {
            drawPath(path, accent.copy(alpha = .8f), style = Stroke(s))
        }
    }
}

/**
 * A sheet that floats inside the safe area (side and bottom margins), so every corner is visible: the
 * skin's sheet corner at the top and the same language, a step smaller, at the bottom.
 */
val Skin.floatingSheetShape: Shape
    get() = when (kind) {
        SkinKind.HUD -> CutCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 12.dp, bottomStart = 12.dp)
        SkinKind.TERMINAL -> RoundedCornerShape(6.dp)
        SkinKind.RETRO -> RectangleShape
        SkinKind.DEPTH -> RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp, bottomStart = Radius.l, bottomEnd = Radius.l)
        SkinKind.DRIFT -> RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp, bottomStart = Radius.l, bottomEnd = Radius.l)
        else -> RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl, bottomStart = Radius.l, bottomEnd = Radius.l)
    }

/**
 * Full-screen overlay background with the skin's header ornament. Corner brackets sit inside the safe area
 * (below the status bar, above the navigation bar, clear of cutouts) and follow the display's rounded corners.
 */
fun Modifier.skinScreen(skin: Skin, alpha: Float = 1f): Modifier = composed {
    val frame = rememberSafeFrame()
    drawWithCache {
        val rain = if (skin.kind == SkinKind.TERMINAL) rainColumns(size, density) else emptyList()
        onDrawBehind {
            drawRect(skin.panelBrush, alpha = alpha)
            if (rain.isNotEmpty()) drawRain(skin, rain)
            if (skin.kind == SkinKind.HUD) {
                screenBrackets(frame, skin.accent.copy(alpha = .7f), 1.5.dp.toPx())
                ornament(skin, header = true, brackets = false)
            } else {
                ornament(skin, header = true)
            }
        }
    }
}

/**
 * Fades the bottom [height] of scrolling content to nothing instead of hard-clipping it, so the last rows dissolve
 * into the panel (and never collide with the HUD's bottom corner brackets). [inset] moves the fade up from the
 * bottom (px, e.g. a half-open sheet whose visible bottom is above its measured one); [active] turns it off (nothing
 * below to hint at). One offscreen layer and a cached mask: nothing is allocated per frame.
 */
fun Modifier.bottomEdgeFade(height: Dp = 24.dp, inset: () -> Float = { 0f }, active: () -> Boolean = { true }): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val h = height.toPx()
        val mask = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = 0f, endY = h)
        val band = Size(size.width, h)
        onDrawWithContent {
            drawContent()
            if (!active()) return@onDrawWithContent
            translate(top = size.height - inset() - h) { drawRect(mask, size = band, blendMode = BlendMode.DstIn) }
        }
    }

/** The full-screen pages' edge fade: tall enough to cover the bottom corner brackets above the navigation bar. */
fun Modifier.pageEdgeFade(): Modifier = bottomEdgeFade(PageEdgeFade)

private val PageEdgeFade = 40.dp

// --- Safe frame -------------------------------------------------------------------------------

/** Safe-area insets (px) plus the display's rounded-corner radii (px, 0 where square or unknown). */
@Immutable
data class SafeFrame(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val radiusTopLeft: Float = 0f, val radiusTopRight: Float = 0f,
    val radiusBottomLeft: Float = 0f, val radiusBottomRight: Float = 0f,
)

/** The window's safe drawing area and, on API 31+, its rounded display corners. */
@Composable
fun rememberSafeFrame(): SafeFrame {
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing
    val view = LocalView.current
    val left = insets.getLeft(density, dir).toFloat()
    val top = insets.getTop(density).toFloat()
    val right = insets.getRight(density, dir).toFloat()
    val bottom = insets.getBottom(density).toFloat()
    return remember(left, top, right, bottom, view) {
        val radii = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wi = view.rootWindowInsets
            fun r(pos: Int) = wi?.getRoundedCorner(pos)?.radius?.toFloat() ?: 0f
            listOf(
                r(RoundedCorner.POSITION_TOP_LEFT), r(RoundedCorner.POSITION_TOP_RIGHT),
                r(RoundedCorner.POSITION_BOTTOM_LEFT), r(RoundedCorner.POSITION_BOTTOM_RIGHT),
            )
        } else listOf(0f, 0f, 0f, 0f)
        SafeFrame(left, top, right, bottom, radii[0], radii[1], radii[2], radii[3])
    }
}

/**
 * Holo brackets in the four screen corners: [Space.m] inside the safe area. Near a rounded display corner the
 * bracket's elbow is rounded to stay concentric with the glass edge (and pushed in far enough to clear it).
 */
fun DrawScope.screenBrackets(frame: SafeFrame, color: Color, strokeWidth: Float, length: Float = 18.dp.toPx()) {
    val m = Space.m.toPx()
    val (w, h) = size
    data class Corner(val x: Float, val y: Float, val sx: Float, val sy: Float, val radius: Float, val edgeX: Float, val edgeY: Float)
    val corners = listOf(
        Corner(frame.left + m, frame.top + m, 1f, 1f, frame.radiusTopLeft, frame.left, frame.top),
        Corner(w - frame.right - m, frame.top + m, -1f, 1f, frame.radiusTopRight, frame.right, frame.top),
        Corner(frame.left + m, h - frame.bottom - m, 1f, -1f, frame.radiusBottomLeft, frame.left, frame.bottom),
        Corner(w - frame.right - m, h - frame.bottom - m, -1f, -1f, frame.radiusBottomRight, frame.right, frame.bottom),
    )
    val path = Path()
    for (k in corners) {
        // Only round the elbow when the bracket actually sits inside the display's corner curve.
        val inCurve = k.radius > 0f && k.edgeX < k.radius && k.edgeY < k.radius
        val elbow = if (inCurve) (k.radius - m).coerceIn(0f, length * .8f) else 0f
        path.reset()
        path.moveTo(k.x + length * k.sx, k.y)
        if (elbow > 0f) {
            path.lineTo(k.x + elbow * k.sx, k.y)
            path.quadraticTo(k.x, k.y, k.x, k.y + elbow * k.sy)
        } else {
            path.lineTo(k.x, k.y)
        }
        path.lineTo(k.x, k.y + length * k.sy)
        drawPath(path, color, style = Stroke(strokeWidth))
    }
}

private fun DrawScope.ornament(skin: Skin, header: Boolean, brackets: Boolean = true) {
    val w = size.width
    val h = size.height
    val a = skin.accent
    when (skin.kind) {
        SkinKind.HUD -> {
            // Corner brackets.
            val l = 18.dp.toPx()
            val m = (if (header) 10 else 6).dp.toPx()
            val s = 1.5.dp.toPx()
            fun bracket(x: Float, y: Float, dx: Float, dy: Float) {
                drawLine(a.copy(alpha = .7f), Offset(x, y), Offset(x + l * dx, y), s)
                drawLine(a.copy(alpha = .7f), Offset(x, y), Offset(x, y + l * dy), s)
            }
            if (brackets) {
                bracket(m, m, 1f, 1f)
                bracket(w - m, m, -1f, 1f)
                bracket(m, h - m, 1f, -1f)
                bracket(w - m, h - m, -1f, -1f)
            }
            when (val occ = skin.occasion) {
                // GALA: gold confetti scattered along the top edge (seeded, static).
                Occasion.NewYear -> {
                    val rnd = Random(2027)
                    repeat(36) {
                        val x = rnd.nextFloat() * w
                        val y = rnd.nextFloat() * 26.dp.toPx() + 4.dp.toPx()
                        val col = if (rnd.nextBoolean()) a else Color(0xFFF7E7CE)
                        drawRect(col.copy(alpha = .55f), Offset(x, y), Size(3.dp.toPx(), 1.5.dp.toPx()))
                    }
                }
                // A thin strip of the flag's colours along the top edge.
                is Occasion.Flag -> {
                    val cols = flagStripeColors(occ.code)
                    val sw = w / cols.size
                    cols.forEachIndexed { i, col -> drawRect(col, Offset(i * sw, 0f), Size(sw + 1f, 3.dp.toPx())) }
                }
                null -> Unit
            }
        }
        SkinKind.EMBER -> {
            // Glowing bottom edge.
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, a.copy(alpha = .30f)), startY = h - 90.dp.toPx(), endY = h),
                topLeft = Offset(0f, h - 90.dp.toPx()), size = Size(w, 90.dp.toPx()),
            )
            drawLine(a.copy(alpha = .8f), Offset(w * .1f, h - 1.dp.toPx()), Offset(w * .9f, h - 1.dp.toPx()), 1.5.dp.toPx())
        }
        SkinKind.FROST -> {
            // Crystal ornaments in the top corners.
            for (corner in listOf(Offset(0f, 0f), Offset(w, 0f))) {
                val dir = if (corner.x == 0f) 1f else -1f
                for (k in 0 until 5) {
                    val ang = (PI / 2 * k / 4).toFloat()
                    val len = (26 + (k % 2) * 14).dp.toPx()
                    val end = corner + Offset(cos(ang) * len * dir, sin(ang) * len)
                    drawLine(Color.White.copy(alpha = .28f), corner, end, 1.dp.toPx(), StrokeCap.Round)
                    drawLine(Color.White.copy(alpha = .18f), lerpOffset(corner, end, .6f), lerpOffset(corner, end, .6f) + Offset(6.dp.toPx() * dir, -4.dp.toPx()), 1.dp.toPx())
                }
            }
        }
        SkinKind.DEPTH -> {
            // Soft caustic band near the top.
            val top = if (header) 6.dp.toPx() else 0f
            for (k in 0 until 3) {
                val p = Path()
                val y0 = top + (18 + k * 12).dp.toPx()
                p.moveTo(0f, y0)
                var x = 0f
                while (x <= w) {
                    p.lineTo(x, y0 + sin((x / w) * 6.28f * (1.5f + k * .4f) + k) * 5.dp.toPx())
                    x += 12f
                }
                drawPath(p, a.copy(alpha = .10f - k * .02f), style = Stroke(2.dp.toPx()))
            }
        }
        SkinKind.DRIFT -> {
            // Drifting wisps along the edges.
            for (k in 0 until 3) {
                val y = h * (.18f + k * .3f)
                val p = Path().apply {
                    moveTo(-10f, y)
                    cubicTo(w * .3f, y - 30.dp.toPx(), w * .6f, y + 24.dp.toPx(), w + 10f, y - 10.dp.toPx())
                }
                drawPath(p, skin.accent.copy(alpha = .06f), style = Stroke(10.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        SkinKind.RETRO -> {
            // A dotted rule under the header, like a printed form.
            if (header) {
                val y = 2.dp.toPx()
                var x = 0f
                while (x < w) {
                    drawRect(skin.ink.copy(alpha = .5f), Offset(x, y), Size(2.dp.toPx(), 2.dp.toPx())); x += 6.dp.toPx()
                }
            }
        }
        SkinKind.TERMINAL, SkinKind.MINIMAL -> Unit
    }
}

private fun lerpOffset(a: Offset, b: Offset, t: Float) = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

private data class RainColumn(val x: Float, val glyphs: String, val len: Int)

private fun rainColumns(size: Size, density: Float): List<RainColumn> {
    val rnd = Random(7)
    val glyphs = "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄ0123456789"
    val step = 16f * density
    return (0 until (size.width / step).toInt()).map { i ->
        val len = 2 + rnd.nextInt(5)
        RainColumn(i * step + step / 2, String(CharArray(len) { glyphs[rnd.nextInt(glyphs.length)] }), len)
    }
}

/** A faint, static band of code rain across the top of terminal overlays. */
private fun DrawScope.drawRain(skin: Skin, cols: List<RainColumn>) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 11.dp.toPx()
        textAlign = Paint.Align.CENTER
    }
    val line = 13.dp.toPx()
    for (col in cols) {
        col.glyphs.forEachIndexed { r, ch ->
            val fade = 1f - r / col.len.toFloat()
            paint.color = skin.accent.copy(alpha = .16f * fade).toArgb()
            drawContext.canvas.nativeCanvas.drawText(ch.toString(), col.x, line * (r + 1), paint)
        }
    }
}

/**
 * One-shot opening flourish per skin (scan line, frost sheen, ripple), drawn over the panel.
 * It runs once when the overlay appears, so nothing keeps requesting frames afterwards.
 */
@Composable
fun SkinOpenFx(skin: Skin, modifier: Modifier = Modifier) {
    if (skin.kind !in setOf(SkinKind.HUD, SkinKind.FROST, SkinKind.DEPTH, SkinKind.TERMINAL)) return
    if (LocalReduceMotion.current) return
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { t.animateTo(1f, tween(if (skin.kind == SkinKind.DEPTH) 700 else 520, easing = LinearEasing)) }
    Canvas(modifier.fillMaxSize()) {
        val p = t.value
        if (p >= 1f) return@Canvas
        val w = size.width
        val h = size.height
        when (skin.kind) {
            SkinKind.HUD, SkinKind.TERMINAL -> {
                val y = h * p
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, skin.accent.copy(alpha = .22f * (1 - p))), startY = y - 60.dp.toPx(), endY = y),
                    topLeft = Offset(0f, y - 60.dp.toPx()), size = Size(w, 60.dp.toPx()),
                )
                drawLine(skin.accent.copy(alpha = .6f * (1 - p)), Offset(0f, y), Offset(w, y), 1.dp.toPx())
            }
            SkinKind.FROST -> {
                val x = -w * .3f + w * 1.6f * p
                drawRect(
                    Brush.linearGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = .16f), Color.Transparent),
                        start = Offset(x - 80.dp.toPx(), 0f), end = Offset(x + 80.dp.toPx(), h * .4f),
                    ),
                )
            }
            SkinKind.DEPTH -> {
                val r = (w + h) * .6f * p
                drawCircle(skin.accent.copy(alpha = .35f * (1 - p)), r, Offset(w / 2, 0f), style = Stroke(2.dp.toPx()))
                drawCircle(skin.accent.copy(alpha = .2f * (1 - p)), r * .7f, Offset(w / 2, 0f), style = Stroke(1.dp.toPx()))
            }
            else -> Unit
        }
    }
}

// --- Contrast ---------------------------------------------------------------------------------

/** WCAG contrast ratio between two opaque colours. */
fun contrast(a: Color, b: Color): Float {
    val la = a.luminance() + .05f
    val lb = b.luminance() + .05f
    return if (la > lb) la / lb else lb / la
}
