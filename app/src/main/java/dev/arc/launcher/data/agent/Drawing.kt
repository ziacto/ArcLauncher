package dev.arc.launcher.data.agent

import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** A point; normalized (0..1 of a box, y down) or screen pixels depending on context. */
data class Pt(val x: Float, val y: Float)

typealias Stroke = List<Pt>

enum class DrawShape { LINE, CIRCLE, SQUARE, STAR, HEART, ARROW, SMILEY, SPIRAL, CHECK, CROSS;
    companion object {
        fun of(name: String): DrawShape? = entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
    }
}

/** Builds normalized stroke paths for shapes, text and freehand input, and maps them onto the screen. */
object DrawPaths {
    const val MAX_STROKES = 20
    const val MAX_POINTS = 200
    /** Margin kept free inside the target box, as a fraction of its size. */
    const val INSET = 0.08f

    fun shape(s: DrawShape): List<Stroke> = when (s) {
        DrawShape.LINE -> listOf(listOf(Pt(0f, .5f), Pt(1f, .5f)))
        DrawShape.CIRCLE -> listOf(ring(.5f, .5f, .5f))
        DrawShape.SQUARE -> listOf(listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(1f, 1f), Pt(0f, 1f), Pt(0f, 0f)))
        DrawShape.STAR -> listOf((0..10).map { i ->
            val r = if (i % 2 == 0) .5f else .2f
            val a = -PI / 2 + i * PI / 5
            Pt(.5f + r * cos(a).toFloat(), .5f + r * sin(a).toFloat())
        })
        DrawShape.HEART -> listOf(heart())
        DrawShape.ARROW -> listOf(listOf(Pt(0f, .5f), Pt(1f, .5f)), listOf(Pt(.7f, .2f), Pt(1f, .5f), Pt(.7f, .8f)))
        DrawShape.SMILEY -> listOf(
            ring(.5f, .5f, .5f),
            ring(.33f, .38f, .05f, 12),
            ring(.67f, .38f, .05f, 12),
            (0..16).map { i -> val a = PI * (.15 + .7 * i / 16.0); Pt(.5f + .28f * cos(a).toFloat(), .55f + .2f * sin(a).toFloat()) },
        )
        DrawShape.SPIRAL -> listOf((0..96).map { i ->
            val t = i / 96f
            val a = t * 3 * 2 * PI
            Pt(.5f + .5f * t * cos(a).toFloat(), .5f + .5f * t * sin(a).toFloat())
        })
        DrawShape.CHECK -> listOf(listOf(Pt(0f, .55f), Pt(.35f, .9f), Pt(1f, .1f)))
        DrawShape.CROSS -> listOf(listOf(Pt(0f, 0f), Pt(1f, 1f)), listOf(Pt(1f, 0f), Pt(0f, 1f)))
    }

    /** Closed polygon approximating a circle (first point repeated at the end). */
    private fun ring(cx: Float, cy: Float, r: Float, n: Int = 48): Stroke =
        (0..n).map { i -> val a = 2 * PI * i / n; Pt(cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat()) }

    /** The classic parametric heart, scaled into the unit box and closed. */
    private fun heart(n: Int = 64): Stroke {
        val raw = (0..n).map { i ->
            val t = 2 * PI * i / n
            val x = 16 * sin(t).pow(3)
            val y = -(13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t))
            x.toFloat() to y.toFloat()
        }
        val minX = raw.minOf { it.first }; val maxX = raw.maxOf { it.first }
        val minY = raw.minOf { it.second }; val maxY = raw.maxOf { it.second }
        val pts = raw.map { (x, y) -> Pt((x - minX) / (maxX - minX), (y - minY) / (maxY - minY)) }
        return pts.dropLast(1) + pts.first()
    }

    /**
     * Lays [text] out on one line inside a box of the given aspect (width / height), centred, letters
     * on a common baseline. Glyph cells are 0.6 × the cap height wide with a 0.2 gap.
     */
    fun text(text: String, aspect: Float): List<Stroke> {
        val chars = text.uppercase(Locale.ROOT).toList()
        if (chars.isEmpty()) return emptyList()
        val cellW = .6f; val gap = .2f
        val unitsW = chars.size * cellW + (chars.size - 1) * gap
        val s = minOf(aspect / unitsW, 1f) // cap height as a fraction of the box height
        val xOff = (aspect - unitsW * s) / 2f // in height units
        val yOff = (1f - s) / 2f
        val out = ArrayList<Stroke>()
        chars.forEachIndexed { i, ch ->
            val x0 = xOff + i * (cellW + gap) * s
            StrokeFont.glyph(ch).forEach { stroke ->
                out += stroke.map { p -> Pt((x0 + p.x * cellW * s) / aspect, yOff + p.y * s) }
            }
        }
        return out
    }

    /** Caps strokes/points and clamps freehand input into 0..1. */
    fun sanitize(strokes: List<Stroke>): List<Stroke> = strokes.take(MAX_STROKES)
        .map { s -> s.take(MAX_POINTS).map { Pt(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) } }
        .filter { it.isNotEmpty() }

    /** Maps normalized strokes into [box] (screen pixels), keeping an [INSET] margin. */
    fun toScreen(strokes: List<Stroke>, box: Box, inset: Float = INSET): List<Stroke> {
        val ix = box.width * inset; val iy = box.height * inset
        val w = box.width - 2 * ix; val h = box.height - 2 * iy
        return strokes.map { s -> s.map { Pt(box.left + ix + it.x * w, box.top + iy + it.y * h) } }
    }
}

/**
 * Android caps how much one stroke may carry, so long paths are sent as continued strokes. Each chunk
 * starts where the previous one ended (continueStroke requires it).
 */
object StrokeSplitter {
    fun split(points: Stroke, maxPoints: Int = 60): List<Stroke> {
        if (points.size <= maxPoints) return listOf(points)
        val out = ArrayList<Stroke>()
        var start = 0
        while (start < points.lastIndex) {
            val end = minOf(start + maxPoints - 1, points.lastIndex)
            out += points.subList(start, end + 1)
            start = end
        }
        return out
    }

    fun length(points: Stroke): Float = points.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }.sum()

    /** 300–900 ms per stroke, longer for longer paths; a dot gets a short press. */
    fun durationMs(points: Stroke): Long = (300 + length(points) * .6f).toLong().coerceIn(300, 900)
}

/** Where drawing is never allowed: the lock screen, system UI, and anything that looks like a PIN or pattern pad. */
object DrawSafety {
    private val forbiddenWords = setOf("pattern", "pin", "lock", "lockscreen", "keyguard", "passcode", "unlock", "password")

    /** Splits "com.android.LockPatternView" / "pin_entry" / "LockScreen" into lower-case words. */
    internal fun words(s: String?): Set<String> = s.orEmpty()
        .replace(Regex("([a-z])([A-Z])"), "$1 $2")
        .lowercase(Locale.ROOT)
        .split(Regex("[^a-z]+"))
        .filter { it.isNotEmpty() }
        .toSet()

    fun refusal(packageName: String?, keyguardLocked: Boolean, target: SnapNode?, title: String?): String? {
        if (keyguardLocked) return "The phone is locked. The agent never draws on the lock screen."
        if (packageName == "com.android.systemui") return "Drawing on system UI isn't allowed."
        val names = words(target?.ref?.className) + words(target?.viewId) + words(target?.label) + words(title)
        if (names.any { it in forbiddenWords }) return "That looks like a PIN, pattern or lock screen. The agent never draws unlock patterns."
        return null
    }
}

/** Single-stroke vector font: polylines in a unit cell (x 0..1, y 0..1 top-down), A–Z, 0–9, basic punctuation. */
object StrokeFont {
    private fun s(vararg xy: Float): Stroke = xy.toList().chunked(2).map { Pt(it[0], it[1]) }
    private val dot = s(.45f, .93f, .55f, .93f, .55f, 1f, .45f, 1f, .45f, .93f)
    private val ring = s(.5f, 0f, .15f, .15f, 0f, .5f, .15f, .85f, .5f, 1f, .85f, .85f, 1f, .5f, .85f, .15f, .5f, 0f)

    private val glyphs: Map<Char, List<Stroke>> = mapOf(
        'A' to listOf(s(0f, 1f, .5f, 0f, 1f, 1f), s(.25f, .5f, .75f, .5f)),
        'B' to listOf(s(0f, 1f, 0f, 0f, .7f, 0f, .9f, .12f, .9f, .38f, .7f, .5f, 0f, .5f), s(.7f, .5f, 1f, .62f, 1f, .88f, .7f, 1f, 0f, 1f)),
        'C' to listOf(s(1f, .1f, .8f, 0f, .2f, 0f, 0f, .2f, 0f, .8f, .2f, 1f, .8f, 1f, 1f, .9f)),
        'D' to listOf(s(0f, 0f, 0f, 1f, .6f, 1f, 1f, .7f, 1f, .3f, .6f, 0f, 0f, 0f)),
        'E' to listOf(s(1f, 0f, 0f, 0f, 0f, 1f, 1f, 1f), s(0f, .5f, .7f, .5f)),
        'F' to listOf(s(1f, 0f, 0f, 0f, 0f, 1f), s(0f, .5f, .7f, .5f)),
        'G' to listOf(s(1f, .1f, .8f, 0f, .2f, 0f, 0f, .2f, 0f, .8f, .2f, 1f, .8f, 1f, 1f, .8f, 1f, .55f, .55f, .55f)),
        'H' to listOf(s(0f, 0f, 0f, 1f), s(1f, 0f, 1f, 1f), s(0f, .5f, 1f, .5f)),
        'I' to listOf(s(.5f, 0f, .5f, 1f), s(.2f, 0f, .8f, 0f), s(.2f, 1f, .8f, 1f)),
        'J' to listOf(s(1f, 0f, 1f, .8f, .8f, 1f, .2f, 1f, 0f, .8f)),
        'K' to listOf(s(0f, 0f, 0f, 1f), s(1f, 0f, 0f, .55f), s(.3f, .4f, 1f, 1f)),
        'L' to listOf(s(0f, 0f, 0f, 1f, 1f, 1f)),
        'M' to listOf(s(0f, 1f, 0f, 0f, .5f, .6f, 1f, 0f, 1f, 1f)),
        'N' to listOf(s(0f, 1f, 0f, 0f, 1f, 1f, 1f, 0f)),
        'O' to listOf(ring),
        'P' to listOf(s(0f, 1f, 0f, 0f, .8f, 0f, 1f, .15f, 1f, .35f, .8f, .5f, 0f, .5f)),
        'Q' to listOf(ring, s(.6f, .7f, 1f, 1f)),
        'R' to listOf(s(0f, 1f, 0f, 0f, .8f, 0f, 1f, .15f, 1f, .35f, .8f, .5f, 0f, .5f), s(.4f, .5f, 1f, 1f)),
        'S' to listOf(s(1f, .1f, .8f, 0f, .2f, 0f, 0f, .15f, 0f, .35f, .2f, .5f, .8f, .5f, 1f, .65f, 1f, .85f, .8f, 1f, .2f, 1f, 0f, .9f)),
        'T' to listOf(s(0f, 0f, 1f, 0f), s(.5f, 0f, .5f, 1f)),
        'U' to listOf(s(0f, 0f, 0f, .8f, .2f, 1f, .8f, 1f, 1f, .8f, 1f, 0f)),
        'V' to listOf(s(0f, 0f, .5f, 1f, 1f, 0f)),
        'W' to listOf(s(0f, 0f, .25f, 1f, .5f, .4f, .75f, 1f, 1f, 0f)),
        'X' to listOf(s(0f, 0f, 1f, 1f), s(1f, 0f, 0f, 1f)),
        'Y' to listOf(s(0f, 0f, .5f, .5f, 1f, 0f), s(.5f, .5f, .5f, 1f)),
        'Z' to listOf(s(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)),
        '0' to listOf(ring, s(.8f, .2f, .2f, .8f)),
        '1' to listOf(s(.25f, .2f, .55f, 0f, .55f, 1f), s(.25f, 1f, .85f, 1f)),
        '2' to listOf(s(0f, .2f, .2f, 0f, .8f, 0f, 1f, .2f, 1f, .4f, 0f, 1f, 1f, 1f)),
        '3' to listOf(s(0f, .1f, .2f, 0f, .8f, 0f, 1f, .15f, 1f, .35f, .8f, .5f, .4f, .5f), s(.8f, .5f, 1f, .65f, 1f, .85f, .8f, 1f, .2f, 1f, 0f, .9f)),
        '4' to listOf(s(.8f, 1f, .8f, 0f, 0f, .7f, 1f, .7f)),
        '5' to listOf(s(1f, 0f, 0f, 0f, 0f, .45f, .7f, .45f, 1f, .6f, 1f, .85f, .75f, 1f, 0f, 1f)),
        '6' to listOf(s(.9f, .05f, .5f, 0f, .1f, .2f, 0f, .6f, .1f, .9f, .5f, 1f, .9f, .9f, 1f, .7f, .9f, .5f, .5f, .45f, .1f, .55f)),
        '7' to listOf(s(0f, 0f, 1f, 0f, .35f, 1f)),
        '8' to listOf(s(.5f, .5f, .1f, .35f, .1f, .12f, .5f, 0f, .9f, .12f, .9f, .35f, .5f, .5f, .05f, .68f, .05f, .88f, .5f, 1f, .95f, .88f, .95f, .68f, .5f, .5f)),
        '9' to listOf(s(.9f, .45f, .5f, .55f, .1f, .45f, 0f, .25f, .15f, .05f, .5f, 0f, .85f, .08f, 1f, .35f, .9f, .75f, .5f, 1f, .1f, .95f)),
        '.' to listOf(dot),
        ',' to listOf(s(.55f, .85f, .45f, 1f)),
        '!' to listOf(s(.5f, 0f, .5f, .7f), dot),
        '?' to listOf(s(0f, .2f, .2f, 0f, .8f, 0f, 1f, .2f, 1f, .35f, .5f, .55f, .5f, .75f), dot),
        '-' to listOf(s(.15f, .5f, .85f, .5f)),
        ':' to listOf(s(.45f, .25f, .55f, .25f, .55f, .32f, .45f, .32f, .45f, .25f), dot),
        '\'' to listOf(s(.5f, 0f, .5f, .25f)),
    )

    /** Strokes for [c] (letters are drawn upper-case); unknown characters and spaces draw nothing. */
    fun glyph(c: Char): List<Stroke> = glyphs[c.uppercaseChar()].orEmpty()

    fun supports(c: Char) = c == ' ' || glyphs.containsKey(c.uppercaseChar())
}
