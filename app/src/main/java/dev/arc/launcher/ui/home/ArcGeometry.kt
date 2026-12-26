package dev.arc.launcher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import dev.arc.launcher.data.ArcStyleIds
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The user's ARC STYLE picks (Prefs → STYLE sheet). The defaults are the classic look, so a fresh
 * install and anyone who never opens the section see exactly what they always did.
 */
data class ArcStyle(
    /** [ArcStyleIds] SWEEP_*: how deep the ")" bows. Tight curves hard, wide is gentler (larger radius). */
    val sweep: Int = ArcStyleIds.SWEEP_CLASSIC,
    /** Mirror the whole composition: rail on the left, dial on the right, arc bowing left. */
    val leftHanded: Boolean = false,
    /** [ArcStyleIds] DENSITY_*: icon and slot size. */
    val density: Int = ArcStyleIds.DENSITY_CLASSIC,
    /** Smaller dial; the arc moves in with it, leaving labels more room. */
    val dialCompact: Boolean = false,
)

/**
 * Screen layout in pixels. Apps sit on a circle whose centre is off-screen to the left, so they
 * trace a ")" from the top-left, bulging toward the rail, and back to the bottom-left.
 * Angles follow Compose's drawArc convention: 0 = 3 o'clock, positive = clockwise (downwards).
 *
 * Every coordinate below is in the right-handed frame. Left-handed ([ArcStyle.leftHanded]) is a pure
 * horizontal mirror of it: draw through [mx] / [screen] (or a mirrored canvas for shapes without
 * text), and hand touch points to the in*() tests as they come; they mirror back themselves.
 */
class ArcGeometry(
    val width: Float,
    val height: Float,
    private val density: Float,
    topInset: Float,
    val bottomInset: Float,
    compact: Boolean = false,
    labels: Boolean = true,
    /** Measured bottom of the clock/date/telemetry header (px); 0 until the first layout pass. */
    headerBottom: Float = 0f,
    /** Measured bottom of the STYLE / ⋯ button row (px); 0 until measured. */
    buttonRowBottom: Float = 0f,
    /** Measured height of the mode readout line (px). */
    readoutHeight: Float = 0f,
    val style: ArcStyle = ArcStyle(),
) {
    fun dp(v: Float) = v * density

    val mirrored = style.leftHanded
    /** Right-handed x → screen x (and back: the mirror is its own inverse). */
    fun mx(x: Float) = if (mirrored) width - x else x
    fun screen(p: Offset) = if (mirrored) Offset(width - p.x, p.y) else p
    /** Screen point → right-handed frame, for hit-testing. */
    fun logical(p: Offset) = screen(p)

    // The shared compact switch wins; otherwise the ARC STYLE density.
    private val dens = if (compact) ArcStyleIds.DENSITY_COMPACT else style.density

    /**
     * Landscape (phones turned sideways, tablets: Android 16 ignores the portrait lock ≥600dp):
     * the header keeps the left side and dial + arc + rail take a column on the right that spans
     * the full height, instead of being squeezed under the header.
     */
    val landscape = width > height
    // Wide portrait screens keep a phone-width composition, centred.
    private val contentWidth = when {
        landscape -> minOf(width * 0.58f, dp(480f))
        width >= dp(600f) -> minOf(width, dp(480f))
        else -> width
    }
    val contentLeft = if (landscape) width - contentWidth else (width - contentWidth) / 2f

    // Icons-only arcs get bigger icons, like the reference look.
    val iconSize = dp(
        when (dens) {
            ArcStyleIds.DENSITY_COMPACT -> if (labels) 38f else 44f
            ArcStyleIds.DENSITY_COMFORTABLE -> if (labels) 52f else 58f
            else -> if (labels) 46f else 52f
        }
    )
    private val slotLength = dp(
        when (dens) {
            ArcStyleIds.DENSITY_COMPACT -> if (labels) 50f else 58f
            ArcStyleIds.DENSITY_COMFORTABLE -> if (labels) 72f else 80f
            else -> if (labels) 62f else 70f
        }
    )

    // A–Z rail: hangs under the button row and ends just below the arc, so bracket and arc read as one frame.
    // Space.m (12dp) from the screen edge, so the bracket's outer line (and its glow) never touches it.
    val railRight = contentLeft + contentWidth - dp(12f)
    val railLeft = railRight - dp(38f)
    private val rowBottom = if (buttonRowBottom > 0f) buttonRowBottom else topInset + dp(56f)
    val bracketTop = rowBottom + dp(4f)
    val railTop = rowBottom + dp(8f) + dp(22f)

    // Header → readout → arc, stacked from measured sizes instead of fixed guesses.
    // In landscape the header sits beside the arc column, so the arc starts under the button row.
    private val header = when {
        landscape -> rowBottom
        headerBottom > 0f -> headerBottom
        else -> topInset + dp(150f)
    }
    val readoutTop = header + dp(8f)
    private val readout = if (readoutHeight > 0f) readoutHeight else dp(16f)
    val arcTop = readoutTop + readout + dp(12f) + iconSize / 2f
    // Bottom: gesture-safe zone + half an icon + a small margin, no dead band.
    val arcBottom = height - bottomInset - dp(24f) - iconSize / 2f - dp(8f)
    val railBottom = (arcBottom + dp(16f)).coerceAtMost(height - bottomInset - dp(12f))
    val bracketBottom = (railBottom + dp(26f)).coerceAtMost(height - bottomInset - dp(2f))

    // App arc
    val cy = (arcTop + arcBottom) / 2f
    // Guard tiny windows (split screen) so the arc never degenerates.
    private val halfSpan = ((arcBottom - arcTop) / 2f).coerceAtLeast(dp(80f))
    // Lens-scaled icon + gap + the label we want to fit must end before the rail.
    private val focusIcon = iconSize * 1.22f
    /** x where the arc meets its top/bottom ends; the mode readout lines up with it. */
    // Sweep moves the arc's ends: nearer the edge bows the ")" deeper (smaller radius), further in flattens it.
    // Never so close to the edge that the end icons (at rest) would touch it: one icon width + 2dp minimum.
    val xEnd = (contentLeft + contentWidth * when (style.sweep) {
        ArcStyleIds.SWEEP_TIGHT -> 0.09f
        ArcStyleIds.SWEEP_WIDE -> 0.26f
        else -> 0.17f
    }).coerceAtLeast(contentLeft + iconSize + dp(2f))
    // Radial dial (declared before the arc: the arc must clear it).
    val dialCenter = Offset(contentLeft + dp(if (style.dialCompact) 50f else 62f), cy)
    val dialCore = dp(if (style.dialCompact) 24f else 28f)
    val dialInner = dp(if (style.dialCompact) 36f else 44f)
    val dialOuter = dp(if (style.dialCompact) 72f else 90f)

    // The dial centre sits inside the arc's circle on the same row, so the arc's closest approach
    // to the dial is at the focus point: clear its outer ring (+14dp) by a 24dp gap (room for the guide line between dial and lens-enlarged icon) there and the
    // whole arc clears it. Labels get whatever room is left (they wrap/marquee), never the dial's.
    private val xClear = dialCenter.x + dialOuter + dp(14f) + dp(24f) + focusIcon / 2f
    // With labels the arc hugs the dial (names wrap to two lines in the remaining width);
    // icons-only arcs may bulge further right, up to 62% of the width.
    private val xMid = if (labels) xClear
    else (railLeft - dp(12f) - focusIcon / 2f).coerceIn(xClear, maxOf(xClear, contentLeft + contentWidth * 0.62f))
    val cx = (xMid * xMid - xEnd * xEnd - halfSpan * halfSpan) / (2f * (xMid - xEnd))
    val radius = xMid - cx
    val thetaMax = asin((halfSpan / radius).coerceAtMost(1f))

    val step = slotLength / radius
    /** Resting limit for items: the first/last app stays fully opaque and clear of the fade. */
    /** Guide track radius: inside the lens-enlarged icons, outside the dial ring. */
    val trackRadius get() = radius - iconSize * 0.61f - dp(14f)

    /** Neighbours of the focus point slide apart by this much so the lens-enlarged icon has room. */
    private val lensPush = step * 0.16f
    val thetaSafe = (thetaMax - step * 0.55f - lensPush).coerceAtLeast(0f)
    val slots = floor(2f * thetaSafe / step).toInt() + 1

    /** Labels end here (right-handed x), clear of the rail bracket; they fade out over [labelFade] before it. */
    val labelEnd = railLeft - dp(10f)
    /** Width of the soft fade a label gets where it would run into the rail. */
    val labelFade = dp(24f)

    /**
     * Widest an item row (icon + gap + label) can ever be: from the icon at the outermost resting slot, where the
     * arc is furthest from the rail, to [labelEnd]. Constant per geometry, so labels are measured once and scroll
     * only moves them; wherever the arc bulges closer, the part reaching the rail fades instead of truncating.
     */
    val rowMaxWidth = (labelEnd - (pointAt(thetaSafe + lensPush).x - iconSize / 2f)).coerceAtLeast(iconSize)

    /** Room for a row at the focus point (θ = 0), where the arc comes closest to the rail. */
    val rowFocusWidth = (labelEnd - (cx + radius - iconSize / 2f)).coerceAtLeast(iconSize)

    /**
     * Item slots the arc keeps composed: the most items [visibleRange] can return plus a small buffer either side.
     * Slots are reused as apps scroll through them, so a fling never creates or disposes a composition.
     */
    val poolSize = ceil(2f * (thetaMax + step) / step).toInt() + 2 + POOL_BUFFER

    /** Short lists are centred on the arc; long ones start at the top and scroll. */
    private fun startTheta(count: Int) = if (count <= slots) -(count - 1) * step / 2f else -thetaSafe

    fun thetaOf(index: Int, count: Int, scroll: Float) = startTheta(count) + index * step - scroll

    /** Where an item at [theta] is drawn: pushed away from the focus point, full push from one slot out. */
    fun displayTheta(theta: Float) = theta + kotlin.math.sign(theta) * lensPush * minOf(1f, abs(theta) / step)

    /** Index of the item resting nearest the arc's focus point (θ = 0). */
    fun focusedIndex(count: Int, scroll: Float) =
        if (count == 0) -1 else ((scroll - startTheta(count)) / step).roundToInt().coerceIn(0, count - 1)

    /** 1 at the focus point, easing to 0 about one slot away. */
    fun focus(theta: Float): Float {
        val x = (1f - abs(theta) / (step * 1.1f)).coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    fun pointAt(theta: Float, r: Float = radius) = Offset(cx + r * cos(theta), cy + r * sin(theta))

    /** [pointAt] on screen (mirrored when left-handed). */
    fun screenPointAt(theta: Float, r: Float = radius) = screen(pointAt(theta, r))

    fun maxScroll(count: Int) = max(0f, (count - 1) * step - 2f * thetaSafe)

    /** The scroll that rests item [index] on the focus point (clamped to the list's ends): the rail's jump target. */
    fun scrollFor(index: Int, count: Int) = (startTheta(count) + index * step).coerceIn(0f, maxScroll(count))

    fun visibleRange(count: Int, scroll: Float): IntRange {
        if (count == 0) return IntRange.EMPTY
        val s0 = startTheta(count)
        val first = floor((-thetaMax - step - s0 + scroll) / step).toInt().coerceAtLeast(0)
        val last = ceil((thetaMax + step - s0 + scroll) / step).toInt().coerceAtMost(count - 1)
        return first..last
    }

    /** 1 within ±[thetaSafe], fading to 0 at thetaMax + step/2. */
    /** Takes a display angle: fully opaque wherever a resting item can be drawn (safe limit + lens push). */
    fun edgeFade(theta: Float): Float {
        val solid = thetaSafe + lensPush
        val over = abs(theta) - solid
        return if (over <= 0f) 1f else (1f - over / (thetaMax + step * 0.5f - solid)).coerceIn(0f, 1f)
    }

    /**
     * Fades an item out as its icon nears the screen edge (x = icon centre, right-handed frame), so items past the
     * arc's ends dissolve before they could be clipped: 0 when the icon's outer edge is 2dp from the edge, 1 half an
     * icon further in. Resting items never reach it ([xEnd] keeps them clear).
     */
    fun sideFade(x: Float): Float =
        ((x - iconSize / 2f - contentLeft - dp(2f)) / (iconSize / 2f)).coerceIn(0f, 1f)

    // Hit tests take screen points.
    fun inRail(p: Offset) = logical(p).x >= railLeft - dp(10f)
    fun inDial(p: Offset): Boolean {
        val q = logical(p)
        return (q - dialCenter).getDistance() <= dialOuter + dp(10f) || (q.x < contentLeft + dp(24f) && abs(q.y - cy) < dp(30f))
    }

    fun inArcBand(p: Offset): Boolean {
        val d = (logical(p) - Offset(cx, cy)).getDistance() - radius
        return d in -dp(56f)..dp(220f) && p.y in (arcTop - dp(40f))..(arcBottom + dp(40f))
    }

    private companion object {
        /** Spare slots beyond the visible range: pre-bound to the next apps either side of it. */
        const val POOL_BUFFER = 4
    }
}

/**
 * Draws [block] in the right-handed frame, mirrored onto the screen when [geo] is left-handed. Only for
 * shapes: text and icons would read backwards, so those are drawn outside at [ArcGeometry.mx] positions.
 */
internal inline fun DrawScope.inArcFrame(geo: ArcGeometry, block: DrawScope.() -> Unit) {
    if (geo.mirrored) scale(-1f, 1f, Offset(geo.width / 2f, 0f), block) else block()
}
