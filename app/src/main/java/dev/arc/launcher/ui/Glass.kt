package dev.arc.launcher.ui

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.PaletteMode
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.skinFrame
import dev.arc.launcher.ui.theme.skinPanel
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.LocalReduceMotion
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.phase
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/*
 * "Liquid glass": ONE material for every glass container (sheets, panels, cards, chips, pills, the Andy panel),
 * built from the same layers everywhere so they all read as the same glass:
 *
 *  1. a faint outer shadow ring for depth (cards and sheets only),
 *  2. a contrast-safe base fill in the theme background colour (the scrim that keeps text ≥ 4.5:1),
 *  3. a translucent tint wash (accent by default),
 *  4. a soft top sheen (white ~11% → 0 over the top ~120dp, eased so it never leaves a visible band),
 *  5. a subtle inner shadow along the bottom edge,
 *  6. a static, cached grain so the gradients never band on 8-bit panels,
 *  7. a 1dp specular rim: bright at the top-left light source, darker at the bottom-right.
 *
 * Behind static surfaces (sheets, panels, the Andy panel) the home itself is blurred on API 31+ ([GlassBackdrop]);
 * that layer is static while a surface covers it, so the blur is computed once, never during arc scrolling.
 * Below API 31 the base fill is simply a little more opaque.
 */

/** How much of the material a container gets: chips stay light, sheets get the deepest fill and shadow. */
enum class GlassLevel(internal val fill: Float, internal val fillNoBlur: Float, internal val elevation: Dp) {
    /** Small pills, chips and buttons sitting on the home screen. */
    Chip(.42f, .50f, 0.dp),

    /** Cards, banners and menus. */
    Card(.58f, .70f, 2.dp),

    /** Bottom sheets and panels that cover home (the home is blurred behind them on API 31+). */
    Sheet(.80f, .90f, 6.dp),
}

/** Whether this device can blur the content behind glass (RenderEffect, API 31+). */
val glassBlurSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * The shared glass material. [tint] washes the body (accent by default), [selected] strengthens it for an active
 * option, and [backdrop] says whether the content behind is being blurred (then the fill can be lighter).
 * Every brush and path is built once per size in the cache block: drawing allocates nothing.
 */
fun Modifier.liquidGlass(
    shape: Shape,
    c: ArcColors,
    level: GlassLevel = GlassLevel.Card,
    tint: Color = c.glassTint,
    selected: Boolean = false,
    backdrop: Boolean = level == GlassLevel.Sheet && glassBlurSupported,
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val w = size.width
    val h = size.height
    val look = GlassLook.of(c.mode)
    // AMOLED: sheets are opaque black and smaller glass is near-black; Light: a pale, slightly denser base.
    val fill = if (backdrop) level.fill else level.fillNoBlur
    val base = c.bg.copy(alpha = when (c.mode) {
        PaletteMode.Amoled -> if (level == GlassLevel.Sheet) 1f else (fill + .30f).coerceAtMost(.94f)
        PaletteMode.Light -> (fill + .12f).coerceAtMost(.97f)
        PaletteMode.Dark -> fill
    })
    val wash = tint.copy(alpha = (if (selected) .18f else .06f) * look.wash)
    val sheenH = min(h, 120.dp.toPx()).coerceAtLeast(1f)
    val sheen = Brush.verticalGradient(
        0f to Color.White.copy(alpha = .11f * look.sheen),
        .35f to Color.White.copy(alpha = .055f * look.sheen),
        .7f to Color.White.copy(alpha = .015f * look.sheen),
        1f to Color.Transparent,
        endY = sheenH,
    )
    val shadeH = min(h * .35f, 28.dp.toPx()).coerceAtLeast(1f)
    val shade = Brush.verticalGradient(
        0f to Color.Transparent,
        1f to Color.Black.copy(alpha = .16f * look.shade),
        startY = h - shadeH,
        endY = h,
    )
    val rim = when (c.mode) {
        // Crisp 1dp accent rim, evenly lit: no white glare on black.
        PaletteMode.Amoled -> Brush.linearGradient(
            0f to tint.copy(alpha = .70f),
            .5f to tint.copy(alpha = .38f),
            1f to tint.copy(alpha = .55f),
            start = Offset.Zero,
            end = Offset(w, h),
        )
        // On pale glass the light edge is white and the shadow edge a soft grey-tint, so the outline still reads.
        PaletteMode.Light -> Brush.linearGradient(
            0f to Color.White.copy(alpha = .95f),
            .35f to tint.copy(alpha = .22f),
            1f to Color.Black.copy(alpha = .22f),
            start = Offset.Zero,
            end = Offset(w, h),
        )
        PaletteMode.Dark -> Brush.linearGradient(
            0f to Color.White.copy(alpha = .55f),
            .32f to Color.White.copy(alpha = .14f),
            .62f to tint.copy(alpha = .16f),
            1f to Color.Black.copy(alpha = .38f),
            start = Offset.Zero,
            end = Offset(w, h),
        )
    }
    val rimStroke = Stroke(1.dp.toPx())
    val elev = level.elevation.toPx()
    val shadowNear = Stroke(elev)
    val shadowFar = Stroke(elev * 2.5f)
    val grain = grainBrush()
    onDrawBehind {
        if (elev > 0f && look.shadow > 0f) {
            // Shadow ring outside the shape only, so it never darkens the translucent body.
            clipPath(path, ClipOp.Difference) {
                drawPath(path, Color.Black.copy(alpha = .10f * look.shadow), style = shadowFar)
                drawPath(path, Color.Black.copy(alpha = .16f * look.shadow), style = shadowNear)
            }
        }
        drawPath(path, base)
        drawPath(path, wash)
        if (look.sheen > 0f) drawPath(path, sheen)
        if (look.shade > 0f) drawPath(path, shade)
        if (look.grain > 0f) drawPath(path, grain, alpha = .045f * look.grain)
        drawPath(path, rim, style = rimStroke)
    }
}

/** Per-mode strengths of the glass layers (multipliers on the Dark values). */
private class GlassLook(val wash: Float, val sheen: Float, val shade: Float, val shadow: Float, val grain: Float) {
    companion object {
        private val Dark = GlassLook(1f, 1f, 1f, 1f, 1f)
        /** Pale glass: brighter sheen, a whisper of bottom shade and a soft drop shadow. */
        private val Light = GlassLook(.9f, 2.2f, .35f, .3f, .6f)
        /** Black glass: no sheen glare, no grain, no shade; the rim carries the shape. */
        private val Amoled = GlassLook(.6f, .25f, 0f, 0f, 0f)
        fun of(mode: PaletteMode) = when (mode) {
            PaletteMode.Dark -> Dark
            PaletteMode.Light -> Light
            PaletteMode.Amoled -> Amoled
        }
    }
}

/**
 * The one surface modifier for panels, cards and sheets: the shared glass material plus the skin's frame when
 * liquid glass is on (and the skin allows it), otherwise the skin's solid panel. Use this instead of picking
 * between liquidGlass and skinPanel at each call site, so every container looks the same.
 */
@Composable
fun Modifier.glassSurface(
    shape: Shape? = null,
    level: GlassLevel = GlassLevel.Card,
    selected: Boolean = false,
): Modifier {
    val skin = currentSkin()
    val c = LocalArc.current
    val s = shape ?: skin.cardShape
    return if (LocalGlass.current && skin.glass) liquidGlass(s, c, level, selected = selected).skinFrame(skin, s)
    else skinPanel(skin, s)
}

/**
 * The glass orb for circles drawn directly on a canvas (app icons, the dial core): the same light source,
 * sheen and specular rim as [liquidGlass]. Build it in a drawWithCache block and draw it with [drawGlassOrb].
 */
@Stable
class GlassOrb(center: Offset, val r: Float, c: ArcColors, strength: Float, density: Float) {
    val center = center
    internal val body = Brush.radialGradient(
        listOf(Color.White.copy(alpha = .14f * strength), c.accent.copy(alpha = .06f * strength), Color.White.copy(alpha = .02f)),
        center = center + Offset(-r * .35f, -r * .45f),
        radius = r * 1.6f,
    )
    internal val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = (.55f * strength).coerceAtMost(.8f)),
        .32f to Color.White.copy(alpha = .14f),
        .62f to c.accent.copy(alpha = .30f * strength),
        1f to Color.Black.copy(alpha = .38f),
        start = center - Offset(r, r),
        end = center + Offset(r, r),
    )
    internal val rimWidth = 1.2f * density
    internal val sheenAlpha = (.40f * strength).coerceAtMost(.6f)
    internal val sheenTopLeft = center - Offset(r * .72f, r * .72f)
    internal val sheenSize = Size(r * 1.44f, r * 1.44f)
    internal val sheenWidth = r * .12f
}

/** [rim] = false leaves the specular rim off, for callers that draw their own single accent ring (the dial core). */
fun DrawScope.drawGlassOrb(orb: GlassOrb, fill: Boolean = true, rim: Boolean = true) {
    if (fill) drawCircle(orb.body, orb.r, orb.center)
    // Specular rim: bright at the top-left, darker at the bottom-right (same light as the panels).
    if (rim) drawCircle(orb.rim, orb.r - orb.rimWidth / 2f, orb.center, style = Stroke(orb.rimWidth))
    // Curved highlight lens on the upper-left.
    drawArc(
        Color.White.copy(alpha = orb.sheenAlpha),
        startAngle = 200f, sweepAngle = 60f, useCenter = false,
        topLeft = orb.sheenTopLeft, size = orb.sheenSize,
        style = Stroke(orb.sheenWidth, cap = StrokeCap.Round),
    )
}

/** One-off orb for call sites that draw rarely; hot paths build a [GlassOrb] in their cache block. */
fun DrawScope.glassCircle(center: Offset, r: Float, c: ArcColors, fill: Boolean = true, strength: Float = 1f) =
    drawGlassOrb(GlassOrb(center, r, c, strength, density), fill)

// --- Grain ------------------------------------------------------------------------------------

/** A 64px tile of static monochrome noise, made once per process and repeated as a shader. */
private val grainTile: ImageBitmap by lazy {
    val n = 64
    val rnd = Random(0x61A55)
    val px = IntArray(n * n) {
        val v = rnd.nextInt(256)
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
    android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

private fun grainBrush(): Brush = ShaderBrush(ImageShader(grainTile, TileMode.Repeated, TileMode.Repeated))

// --- Backdrop blur ----------------------------------------------------------------------------

/**
 * Static glass surfaces ask for the home behind them to be blurred while they're shown. The home only
 * applies the blur while at least one asks, and the ambient clock is already frozen under overlays, so the
 * blurred layer doesn't redraw: the blur costs one pass when it changes, not one per frame.
 */
@Stable
class GlassBackdrop {
    internal val requests = mutableIntStateOf(0)
    val active: Boolean get() = requests.intValue > 0
}

val LocalGlassBackdrop = staticCompositionLocalOf { GlassBackdrop() }

/** While composed with [active] = true, blurs the home behind this surface (API 31+, liquid glass on). */
@Composable
fun BlurBehind(active: Boolean = true) {
    val backdrop = LocalGlassBackdrop.current
    val glass = LocalGlass.current
    val on = active && glass && glassBlurSupported
    DisposableEffect(on, backdrop) {
        if (on) backdrop.requests.intValue++
        onDispose { if (on) backdrop.requests.intValue-- }
    }
}

/**
 * Applied to the home layer: a RenderEffect blur while a static glass surface covers it. Never during
 * scrolling (a surface is open, so home can't scroll), and the radius eases in only when motion is allowed.
 */
@Composable
fun Modifier.glassBackdropSource(): Modifier {
    if (!glassBlurSupported) return this
    val backdrop = LocalGlassBackdrop.current
    val reduce = LocalReduceMotion.current
    val target = if (backdrop.active) 1f else 0f
    val t by animateFloatAsState(target, if (reduce) Motion.fade(0) else Motion.fade(Motion.Short), label = "glassBlur")
    return graphicsLayer {
        val r = BACKDROP_BLUR_DP * density * t
        renderEffect = if (r >= .5f) BlurEffect(r, r, TileMode.Clamp) else null
    }
}

private const val BACKDROP_BLUR_DP = 18f

// --- Backdrop colour field ----------------------------------------------------------------------

/** Slowly drifting colour blobs behind the glass, so the panels have something to refract. */
@Composable
fun LiquidBackdrop(c: ArcColors, ambient: Boolean) {
    val time = LocalAmbientTime.current
    val second = lerp(c.accent, Color(0xFF3D5AFE), .55f)
    val third = lerp(c.accent, Color(0xFF00BFA5), .5f)
    // Radial gradients are already soft; a full-screen RenderEffect blur here cost ~5ms GPU per frame.
    // AMOLED: true black, nothing tinted (the home adds only a faint glow around the dial).
    if (c.mode == PaletteMode.Amoled) {
        Spacer(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black) })
        return
    }
    Spacer(
        Modifier.fillMaxSize().drawBehind {
            val w = size.width
            val h = size.height
            val a = if (ambient) time.phase(26f) * (2 * Math.PI).toFloat() else 0.8f
            drawRect(c.bg)
            blob(Offset(w * (.25f + .12f * cos(a)), h * (.38f + .08f * sin(a * 2))), w * .75f, c.accent.copy(alpha = .30f))
            blob(Offset(w * (.85f + .10f * sin(a)), h * (.70f + .10f * cos(a))), w * .70f, second.copy(alpha = .26f))
            blob(Offset(w * (.55f + .15f * cos(a + 2f)), h * (.12f + .05f * sin(a))), w * .55f, third.copy(alpha = .18f))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, c.bg.copy(alpha = .75f)), startY = h * .55f))
        }
    )
}

private fun DrawScope.blob(center: Offset, radius: Float, color: Color) =
    drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), center, radius), radius, center)
