package dev.arc.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.Occasion
import dev.arc.launcher.ui.theme.phase
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val TAU = (2 * PI).toFloat()

/** Strength of a flag behind the home screen: present, never fighting the app labels. */
const val FLAG_BACKDROP_ALPHA = 0.22f

// --- Official colours ---------------------------------------------------------------------------

private object FlagColor {
    val White = Color(0xFFFFFFFF)
    val Black = Color(0xFF000000)
    val AeRed = Color(0xFFEF3340); val AeGreen = Color(0xFF00843D)
    val SaGreen = Color(0xFF006C35)
    val PkGreen = Color(0xFF01411C)
    val InSaffron = Color(0xFFFF9933); val InGreen = Color(0xFF138808); val InNavy = Color(0xFF000080)
    val EgRed = Color(0xFFCE1126); val EgGold = Color(0xFFC09300)
    val JoGreen = Color(0xFF007A3D); val JoRed = Color(0xFFCE1126)
    val PhBlue = Color(0xFF0038A8); val PhRed = Color(0xFFCE1126); val PhGold = Color(0xFFFCD116)
    val GbBlue = Color(0xFF012169); val GbRed = Color(0xFFC8102E)
    val UsRed = Color(0xFFB22234); val UsBlue = Color(0xFF3C3B6E)
    val TrRed = Color(0xFFE30A17)
    val DeRed = Color(0xFFDD0000); val DeGold = Color(0xFFFFCE00)
    val FrBlue = Color(0xFF0055A4); val FrRed = Color(0xFFEF4135)
}

/** The flag's main colours, for thin decorative stripes (panel edges, swatch borders). Raster flags use their build-time palette. */
fun flagStripeColors(code: String): List<Color> = with(FlagColor) {
    when (code) {
        "AE" -> listOf(AeRed, AeGreen, White, Black)
        "SA" -> listOf(SaGreen, White, SaGreen)
        "PK" -> listOf(White, PkGreen, PkGreen)
        "IN" -> listOf(InSaffron, White, InGreen)
        "EG" -> listOf(EgRed, White, Black)
        "JO" -> listOf(Black, White, JoGreen, JoRed)
        "PH" -> listOf(PhBlue, White, PhRed)
        "GB" -> listOf(GbBlue, White, GbRed)
        "US" -> listOf(UsRed, White, UsBlue)
        "TR" -> listOf(TrRed, White, TrRed)
        "DE" -> listOf(Black, DeRed, DeGold)
        "FR" -> listOf(FrBlue, White, FrRed)
        else -> FlagCatalog.palette(code).ifEmpty { listOf(White) }
    }
}

// --- Geometry helpers ---------------------------------------------------------------------------

private fun starPath(cx: Float, cy: Float, outer: Float, inner: Float, points: Int, rotation: Float = -PI.toFloat() / 2f): Path {
    val p = Path()
    for (i in 0 until points * 2) {
        val r = if (i % 2 == 0) outer else inner
        val a = rotation + i * PI.toFloat() / points
        val x = cx + r * cos(a)
        val y = cy + r * sin(a)
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    return p
}

private fun DrawScope.hStripes(w: Float, h: Float, colors: List<Color>, x0: Float = 0f) {
    val sh = h / colors.size
    colors.forEachIndexed { i, c -> drawRect(c, Offset(x0, i * sh), Size(w - x0, sh + 1f)) }
}

private fun DrawScope.vStripes(w: Float, h: Float, colors: List<Color>) {
    val sw = w / colors.size
    colors.forEachIndexed { i, c -> drawRect(c, Offset(i * sw, 0f), Size(sw + 1f, h)) }
}

/** Crescent: a disc with an offset disc of the field colour cut over it. */
private fun DrawScope.crescent(c: Offset, r: Float, cut: Offset, cutR: Float, color: Color, field: Color) {
    drawCircle(color, r, c)
    drawCircle(field, cutR, c + cut)
}

/** India's Ashoka chakra: rim, hub and 24 spokes. */
fun DrawScope.ashokaChakra(c: Offset, r: Float, color: Color, rotationDeg: Float = 0f) {
    drawCircle(color, r, c, style = Stroke(r * .12f))
    drawCircle(color, r * .16f, c)
    rotate(rotationDeg, c) {
        for (i in 0 until 24) {
            val a = i * TAU / 24f
            drawLine(color, c, c + Offset(cos(a) * r * .94f, sin(a) * r * .94f), r * .045f)
        }
    }
}

/** Where animated details sit, shared by the static flag and the live overlay. */
private fun chakraCenter(w: Float, h: Float) = Offset(w / 2f, h / 2f)
private fun chakraRadius(w: Float, h: Float) = min(h / 3f, w / 2f) * .375f
private fun phTriangleApex(w: Float, h: Float) = min(h * .866f, w * .62f)
private fun phSunCenter(w: Float, h: Float) = Offset(phTriangleApex(w, h) / 3f, h / 2f)
private fun phSunRadius(w: Float, h: Float) = min(w, h) * .085f

private fun usCanton(w: Float, h: Float) = Size(w * .4f, h * 7f / 13f)
private fun usStars(w: Float, h: Float): List<Offset> {
    val c = usCanton(w, h)
    val out = ArrayList<Offset>(50)
    for (row in 0 until 9) {
        val y = c.height * (row + 1) / 10f
        if (row % 2 == 0) for (j in 0 until 6) out += Offset(c.width * (2 * j + 1) / 12f, y)
        else for (j in 0 until 5) out += Offset(c.width * (2 * j + 2) / 12f, y)
    }
    return out
}

/**
 * Draws [code]'s flag into a [w]×[h] box at the origin. Stripes stretch to the box; emblems size
 * from the shorter side so they stay in proportion on tall screens. [withChakra] = false leaves
 * India's wheel out so the live backdrop can rotate it on top. Every other country draws its bundled
 * flag-icons raster (decoded here if nothing warmed the cache first).
 */
fun DrawScope.drawFlag(code: String, w: Float, h: Float, withChakra: Boolean = true) = with(FlagColor) {
    val m = min(w, h)
    when (code) {
        "AE" -> {
            hStripes(w, h, listOf(AeGreen, White, Black), x0 = w * .25f)
            drawRect(AeRed, Offset.Zero, Size(w * .25f, h))
        }
        "SA" -> {
            drawRect(SaGreen, Offset.Zero, Size(w, h))
            // Sword only; the shahada calligraphy is deliberately not drawn.
            val y = h * .68f
            val t = m * .035f
            drawRect(White, Offset(w * .22f, y - t / 2), Size(w * .52f, t))
            drawRect(White, Offset(w * .70f, y - t * 1.6f), Size(t * .9f, t * 3.2f))
            val tip = Path().apply { moveTo(w * .22f, y - t / 2); lineTo(w * .17f, y + t * .9f); lineTo(w * .22f, y + t / 2); close() }
            drawPath(tip, White)
        }
        "PK" -> {
            drawRect(PkGreen, Offset.Zero, Size(w, h))
            drawRect(White, Offset.Zero, Size(w * .25f, h))
            val c = Offset(w * .625f, h * .5f)
            val r = m * .30f
            crescent(c, r, Offset(m * .085f, -m * .075f), r * .9f, White, PkGreen)
            drawPath(starPath(c.x + m * .14f, c.y - m * .12f, m * .075f, m * .03f, 5, -PI.toFloat() / 2f + .7f), White)
        }
        "IN" -> {
            hStripes(w, h, listOf(InSaffron, White, InGreen))
            if (withChakra) ashokaChakra(chakraCenter(w, h), chakraRadius(w, h), InNavy)
        }
        "EG" -> {
            hStripes(w, h, listOf(EgRed, White, Black))
            eagle(Offset(w / 2f, h / 2f), min(h / 3f, w / 2f) * .42f, EgGold)
        }
        "JO" -> {
            hStripes(w, h, listOf(Black, White, JoGreen))
            val apex = min(w * .5f, h * .9f)
            val tri = Path().apply { moveTo(0f, 0f); lineTo(apex, h / 2f); lineTo(0f, h); close() }
            drawPath(tri, JoRed)
            drawPath(starPath(apex * .38f, h / 2f, m * .065f, m * .03f, 7), White)
        }
        "PH" -> {
            drawRect(PhBlue, Offset.Zero, Size(w, h / 2f))
            drawRect(PhRed, Offset(0f, h / 2f), Size(w, h / 2f))
            val apex = phTriangleApex(w, h)
            val tri = Path().apply { moveTo(0f, 0f); lineTo(apex, h / 2f); lineTo(0f, h); close() }
            drawPath(tri, White)
            philippineSun(phSunCenter(w, h), phSunRadius(w, h), PhGold)
            val s = m * .035f
            drawPath(starPath(apex * .12f, h * .1f, s, s * .4f, 5), PhGold)
            drawPath(starPath(apex * .12f, h * .9f, s, s * .4f, 5), PhGold)
            drawPath(starPath(apex * .82f, h / 2f, s, s * .4f, 5), PhGold)
        }
        "GB" -> {
            drawRect(GbBlue, Offset.Zero, Size(w, h))
            val t = m * .2f
            drawLine(White, Offset.Zero, Offset(w, h), t)
            drawLine(White, Offset(w, 0f), Offset(0f, h), t)
            drawLine(GbRed, Offset.Zero, Offset(w, h), t / 3f)
            drawLine(GbRed, Offset(w, 0f), Offset(0f, h), t / 3f)
            drawRect(White, Offset(0f, h / 2f - m * .167f), Size(w, m * .333f))
            drawRect(White, Offset(w / 2f - m * .167f, 0f), Size(m * .333f, h))
            drawRect(GbRed, Offset(0f, h / 2f - m * .1f), Size(w, m * .2f))
            drawRect(GbRed, Offset(w / 2f - m * .1f, 0f), Size(m * .2f, h))
        }
        "US" -> {
            val sh = h / 13f
            for (i in 0 until 13) drawRect(if (i % 2 == 0) UsRed else White, Offset(0f, i * sh), Size(w, sh + 1f))
            val canton = usCanton(w, h)
            drawRect(UsBlue, Offset.Zero, canton)
            val r = canton.height * .045f
            usStars(w, h).forEach { drawPath(starPath(it.x, it.y, r, r * .38f, 5), White) }
        }
        "TR" -> {
            drawRect(TrRed, Offset.Zero, Size(w, h))
            val c = Offset(min(w * .36f, h * .5f), h / 2f)
            crescent(c, m * .25f, Offset(m * .0625f, 0f), m * .2f, White, TrRed)
            drawPath(starPath(c.x + m * .29f, c.y, m * .125f, m * .05f, 5, PI.toFloat()), White)
        }
        "DE" -> hStripes(w, h, listOf(Black, DeRed, DeGold))
        "FR" -> vStripes(w, h, listOf(FrBlue, White, FrRed))
        else -> FlagArt.get(code)?.let { drawFlagImage(it, w, h) } ?: drawPaletteStripes(code, w, h)
    }
}

/** The Philippine sun: a disc with eight rays (each a narrow triangle). */
private fun DrawScope.philippineSun(c: Offset, r: Float, color: Color) {
    drawCircle(color, r * .45f, c)
    for (i in 0 until 8) {
        val a = i * TAU / 8f
        val dir = Offset(cos(a), sin(a))
        val side = Offset(-sin(a), cos(a)) * (r * .12f)
        val ray = Path().apply {
            val base = c + dir * (r * .5f)
            moveTo(base.x + side.x, base.y + side.y)
            lineTo(c.x + dir.x * r, c.y + dir.y * r)
            lineTo(base.x - side.x, base.y - side.y)
            close()
        }
        drawPath(ray, color)
    }
}

/** Egypt's eagle, simplified to a recognisable gold silhouette (wings, body, head, tail). */
private fun DrawScope.eagle(c: Offset, s: Float, color: Color) {
    val wing = Path().apply {
        moveTo(c.x, c.y - s * .25f)
        lineTo(c.x - s * .95f, c.y - s * .65f)
        lineTo(c.x - s * .8f, c.y + s * .05f)
        lineTo(c.x - s * .25f, c.y + s * .35f)
        close()
    }
    drawPath(wing, color)
    val right = Path().apply {
        moveTo(c.x, c.y - s * .25f)
        lineTo(c.x + s * .95f, c.y - s * .65f)
        lineTo(c.x + s * .8f, c.y + s * .05f)
        lineTo(c.x + s * .25f, c.y + s * .35f)
        close()
    }
    drawPath(right, color)
    drawRoundRect(color, Offset(c.x - s * .22f, c.y - s * .35f), Size(s * .44f, s * .8f), androidx.compose.ui.geometry.CornerRadius(s * .15f))
    drawCircle(color, s * .16f, Offset(c.x, c.y - s * .5f))
    val tail = Path().apply {
        moveTo(c.x - s * .18f, c.y + s * .42f); lineTo(c.x + s * .18f, c.y + s * .42f)
        lineTo(c.x + s * .3f, c.y + s * .75f); lineTo(c.x - s * .3f, c.y + s * .75f); close()
    }
    drawPath(tail, color)
}

// --- Live backdrops -----------------------------------------------------------------------------

/** Occasion backdrop behind the home screen. Animated parts read only the shared ambient clock. */
@Composable
fun OccasionLayer(c: ArcColors, ambient: Boolean) {
    when (val occ = c.occasion) {
        Occasion.NewYear -> NewYearLayer(c, ambient)
        is Occasion.Flag -> FlagLayer(occ.code, c, ambient)
        null -> Unit
    }
}

@Composable
private fun FlagLayer(code: String, c: ArcColors, ambient: Boolean) {
    val time = LocalAmbientTime.current
    // Raster flags decode off the main thread first; the backdrop simply fades in a frame later.
    if (FlagCatalog.isRaster(code) && rememberFlagArt(code, thumb = false) == null) return
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            // The flag is rendered once at 1/3 resolution (soft at this strength anyway), then waved in slices.
            val bw = (size.width / 3f).toInt().coerceAtLeast(1)
            val bh = (size.height / 3f).toInt().coerceAtLeast(1)
            val img = renderFlagBitmap(code, bw, bh, withChakra = false, density = this)
            val scrim = Brush.horizontalGradient(
                0f to c.bg.copy(alpha = .10f), .3f to c.bg.copy(alpha = .35f), .8f to c.bg.copy(alpha = .5f), 1f to c.bg.copy(alpha = .3f),
            )
            val slices = 18
            val amp = 7.dp.toPx()
            val w = size.width
            val h = size.height
            onDrawBehind {
                val t = if (ambient) time.phase(7f) else .25f
                for (i in 0 until slices) {
                    val sx0 = i * bw / slices
                    val sx1 = (i + 1) * bw / slices
                    val dx0 = (i * w / slices).toInt()
                    val dx1 = ((i + 1) * w / slices).toInt()
                    val u = (i + .5f) / slices
                    // Fixed at the hoist like a real flag; the wave grows toward the fly.
                    val wave = sin(u * TAU * 1.1f - t * TAU)
                    val dy = (wave * amp * u).toInt()
                    drawImage(
                        img, IntOffset(sx0, 0), IntSize(sx1 - sx0, bh), IntOffset(dx0, dy), IntSize(dx1 - dx0, h.toInt()),
                        alpha = FLAG_BACKDROP_ALPHA, filterQuality = FilterQuality.Low,
                    )
                    // Folds catch less light.
                    drawRect(Color.Black.copy(alpha = .06f * (1f + wave)), Offset(dx0.toFloat(), 0f), Size((dx1 - dx0).toFloat(), h))
                }
                flagDetails(code, w, h, if (ambient) time.value else 2f)
                drawRect(scrim)
            }
        }
    )
}

/** Small moving details on top of the waving flag: chakra turning, sun glowing, stars twinkling. */
private fun DrawScope.flagDetails(code: String, w: Float, h: Float, seconds: Float) {
    when (code) {
        "IN" -> ashokaChakra(
            chakraCenter(w, h), chakraRadius(w, h),
            lerp(FlagColor.InNavy, Color.White, .45f).copy(alpha = .35f), rotationDeg = seconds * 12f,
        )
        "PH" -> {
            val glow = .5f + .5f * sin(seconds * 1.6f)
            val c = phSunCenter(w, h)
            val r = phSunRadius(w, h)
            drawCircle(Brush.radialGradient(listOf(FlagColor.PhGold.copy(alpha = .10f + .12f * glow), Color.Transparent), c, r * 2.4f), r * 2.4f, c)
        }
        "US" -> usStars(w, h).forEachIndexed { i, p ->
            if (i % 5 != 0) return@forEachIndexed
            val tw = .5f + .5f * sin(seconds * 2.3f + i * 1.7f)
            drawCircle(Color.White.copy(alpha = .22f * tw), 2.dp.toPx(), p)
        }
    }
}

fun renderFlagBitmap(code: String, w: Int, h: Int, withChakra: Boolean, density: Density): ImageBitmap {
    val img = ImageBitmap(w, h)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(w.toFloat(), h.toFloat())) {
        drawFlag(code, w.toFloat(), h.toFloat(), withChakra)
    }
    return img
}

private class Dust(rnd: Random) {
    val x = rnd.nextFloat()
    val y = rnd.nextFloat()
    val speed = 1 + rnd.nextInt(2)
    val size = rnd.nextFloat()
    val phase = rnd.nextFloat() * TAU
}

@Composable
private fun NewYearLayer(c: ArcColors, ambient: Boolean) {
    val time = LocalAmbientTime.current
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            val skyline = skylinePath(size.width, size.height, density)
            val windows = skylineWindows(size.width, size.height, density)
            val rnd = Random(31)
            val dust = List(40) { Dust(rnd) }
            val cityGlow = Brush.verticalGradient(listOf(Color.Transparent, c.accent.copy(alpha = .07f)), startY = size.height * .6f, endY = size.height)
            onDrawBehind {
                val seconds = if (ambient) time.value else 7.3f
                drawRect(cityGlow)
                drawFireworks(seconds, size.width, size.height, c.accent)
                val t = if (ambient) time.phase(24f) else .4f
                for (p in dust) {
                    val life = (p.y + t * p.speed) % 1f
                    val x = p.x * size.width + sin(life * TAU * 2 + p.phase) * 10.dp.toPx()
                    drawCircle(Color(0xFFF7E7CE).copy(alpha = .18f + .25f * p.size), (.8f + p.size * 1.4f).dp.toPx(), Offset(x, life * size.height))
                }
                drawPath(skyline, Color(0xFF02040C))
                windows.forEachIndexed { i, wpt ->
                    drawCircle(c.accent.copy(alpha = if (i % 3 == 0) .35f else .18f), 1.dp.toPx(), wpt)
                }
            }
        }
    )
}

/** City silhouette along the bottom (seeded, so it never changes between frames). */
fun skylinePath(w: Float, h: Float, density: Float): Path {
    val rnd = Random(1231)
    val base = h
    val p = Path().apply { moveTo(0f, base) }
    var x = 0f
    while (x < w) {
        val bw = (18f + rnd.nextFloat() * 34f) * density
        val bh = (30f + rnd.nextFloat() * 90f) * density * (if (rnd.nextInt(7) == 0) 1.8f else 1f)
        p.lineTo(x, base - bh)
        if (rnd.nextInt(5) == 0) { // a spire
            p.lineTo(x + bw / 2f, base - bh - 26f * density)
        }
        p.lineTo(x + bw, base - bh)
        x += bw
    }
    p.lineTo(w, base); p.close()
    return p
}

private fun skylineWindows(w: Float, h: Float, density: Float): List<Offset> {
    val rnd = Random(77)
    return List(70) { Offset(rnd.nextFloat() * w, h - (8f + rnd.nextFloat() * 80f) * density) }
}

private val FireworkColors = listOf(Color(0xFFFFC94D), Color(0xFFF7E7CE), Color(0xFFFF8FA3), Color(0xFFFFFFFF), Color(0xFFB98CFF))

/**
 * Deterministic fireworks: burst k launches at k·2.5s (trail 0.8s, then 2.8s of sparks with gravity).
 * Driven purely by [seconds], so a frozen clock draws a frozen frame and no state is ever written.
 */
fun DrawScope.drawFireworks(seconds: Float, w: Float, h: Float, accent: Color, scale: Float = 1f) {
    val period = 2.5f
    val launch = .8f
    val life = 2.8f
    val first = floor((seconds - launch - life) / period).toInt()
    val last = floor(seconds / period).toInt()
    for (k in first..last) {
        val age = seconds - k * period
        if (age < 0f || age > launch + life) continue
        val rnd = Random(k * 7919 + 13)
        val x = w * (.15f + .7f * rnd.nextFloat())
        val peak = h * (.12f + .33f * rnd.nextFloat())
        val col = if (rnd.nextInt(4) == 0) accent else FireworkColors[rnd.nextInt(FireworkColors.size)]
        if (age < launch) {
            val u = age / launch
            val e = 1f - (1f - u) * (1f - u)
            val y = h * .92f - (h * .92f - peak) * e
            drawLine(col.copy(alpha = .5f), Offset(x, y + 26.dp.toPx() * scale), Offset(x, y), 1.5.dp.toPx() * scale, StrokeCap.Round)
            drawCircle(col, 2.dp.toPx() * scale, Offset(x, y))
            continue
        }
        val tau = age - launch
        val fade = (1f - tau / life).coerceIn(0f, 1f)
        val n = 40 + rnd.nextInt(21)
        val maxR = min(w, h) * .22f * scale
        val g = h * .02f * scale
        for (i in 0 until n) {
            val a = i * TAU / n + rnd.nextFloat() * .2f
            val speed = .6f + .4f * rnd.nextFloat()
            fun pos(t: Float): Offset {
                val r = maxR * speed * (1f - exp(-2.2f * t))
                return Offset(x + cos(a) * r, peak + sin(a) * r + g * t * t)
            }
            val p = pos(tau)
            val prev = pos((tau - .12f).coerceAtLeast(0f))
            val alpha = fade * sqrt(fade)
            drawLine(col.copy(alpha = alpha * .45f), prev, p, 1.2.dp.toPx() * scale, StrokeCap.Round)
            drawCircle(col.copy(alpha = alpha), 1.8.dp.toPx() * scale * (.4f + .6f * fade), p)
        }
    }
}

/** A flag in its real proportions, for theme pickers. Raster flags use a cached quarter-size thumbnail. */
@Composable
fun MiniFlag(code: String, modifier: Modifier = Modifier) {
    if (!FlagCatalog.isRaster(code)) {
        Canvas(modifier) { drawFlag(code, size.width, size.height) }
        return
    }
    val img = rememberFlagArt(code, thumb = true)
    Canvas(modifier) {
        if (img != null) drawFlagImage(img, size.width, size.height) else drawRect(Color.White.copy(alpha = .06f))
    }
}
