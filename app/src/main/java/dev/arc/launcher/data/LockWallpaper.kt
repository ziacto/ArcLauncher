package dev.arc.launcher.data

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.WindowManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import dev.arc.launcher.ui.theme.ArcTheme
import dev.arc.launcher.ui.theme.Element
import androidx.compose.ui.graphics.drawscope.translate
import dev.arc.launcher.ui.skylinePath
import dev.arc.launcher.ui.drawFireworks
import dev.arc.launcher.ui.drawFlag
import dev.arc.launcher.ui.theme.Occasion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Static per-theme artwork for the system lock screen. ARC can't replace the secure keyguard,
 * but it can give it a wallpaper that matches the theme. The top ~35% (system clock) and the
 * bottom 15% (unlock UI) are kept calm so system text stays readable.
 */
object LockWallpaper {
    private const val BACKUP = "lock_backup.png"

    fun renderThemeArt(theme: ArcTheme, width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val w = width.toFloat()
        val h = height.toFloat()
        val unit = min(w, h) / 400f // ~1dp at 400dp-wide reference
        val rnd = Random(theme.name.hashCode())
        val accent = theme.accent
        val bg = theme.bg

        c.drawColor(bg.toArgb())
        when (theme.element) {
            Element.None -> hud(c, w, h, unit, accent, bg, rnd)
            Element.Water -> water(c, w, h, unit, accent, bg, rnd)
            Element.Air -> air(c, w, h, unit, accent, bg, rnd)
            Element.Fire -> fire(c, w, h, unit, accent, bg, rnd)
            Element.Ice -> ice(c, w, h, unit, accent, bg, rnd)
            Element.Matrix -> matrix(c, w, h, unit, accent, bg, rnd)
            Element.Occasion -> occasion(c, w, h, unit, theme)
        }
        calmBands(c, w, h, bg)
        return bmp
    }

    suspend fun applyLockScreen(ctx: Context, theme: ArcTheme, alsoHome: Boolean) {
        val wm = WallpaperManager.getInstance(ctx)
        val (w, h) = displaySize(ctx)
        val bmp = withContext(Dispatchers.Default) { renderThemeArt(theme, w, h) }
        withContext(Dispatchers.IO) {
            backupOnce(ctx, wm)
            var flags = WallpaperManager.FLAG_LOCK
            if (alsoHome) flags = flags or WallpaperManager.FLAG_SYSTEM
            wm.setBitmap(bmp, null, true, flags)
        }
    }

    suspend fun restore(ctx: Context) = withContext(Dispatchers.IO) {
        val wm = WallpaperManager.getInstance(ctx)
        val file = File(ctx.filesDir, BACKUP)
        val backup = if (file.exists()) BitmapFactory.decodeFile(file.path) else null
        if (backup != null) {
            wm.setBitmap(backup, null, true, WallpaperManager.FLAG_LOCK)
            file.delete()
        } else {
            wm.clear(WallpaperManager.FLAG_LOCK)
        }
    }

    fun displaySize(ctx: Context): Pair<Int, Int> {
        val wm = ctx.getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = ctx.resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    /**
     * Saves the user's current lock wallpaper the first time only; silently skipped if unreadable.
     * Reading needs a storage/wallpaper permission we deliberately don't request, so the
     * SecurityException path (caught by runCatching) is the normal case on modern Android.
     */
    @SuppressLint("MissingPermission")
    private fun backupOnce(ctx: Context, wm: WallpaperManager) {
        val file = File(ctx.filesDir, BACKUP)
        if (file.exists()) return
        runCatching {
            val pfd = wm.getWallpaperFile(WallpaperManager.FLAG_LOCK)
                ?: wm.getWallpaperFile(WallpaperManager.FLAG_SYSTEM)
                ?: return
            pfd.use { fd ->
                val bmp = BitmapFactory.decodeFileDescriptor(fd.fileDescriptor) ?: return
                file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    // --- Artwork ---------------------------------------------------------------------------

    private fun paint(color: Color, alpha: Float = 1f) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.copy(alpha = alpha.coerceIn(0f, 1f)).toArgb() }

    private fun stroke(color: Color, alpha: Float, width: Float) = paint(color, alpha).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
    }

    private fun glow(c: Canvas, cx: Float, cy: Float, r: Float, color: Color, alpha: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy, r, color.copy(alpha = alpha).toArgb(), 0, Shader.TileMode.CLAMP)
        }
        c.drawCircle(cx, cy, r, p)
    }

    /** Darkens the clock area (top) and the unlock area (bottom) toward the background. */
    private fun calmBands(c: Canvas, w: Float, h: Float, bg: Color) {
        val top = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h * .38f, bg.copy(alpha = .85f).toArgb(), 0, Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w, h * .38f, top)
        val bottom = Paint().apply {
            shader = LinearGradient(0f, h * .82f, 0f, h, 0, bg.copy(alpha = .9f).toArgb(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, h * .82f, w, h, bottom)
    }

    private fun hud(c: Canvas, w: Float, h: Float, u: Float, accent: Color, bg: Color, rnd: Random) {
        val cx = w / 2f
        val cy = h * .6f
        glow(c, cx, cy, w * .9f, accent, .16f)
        // Dot grid
        val dot = paint(accent, .10f)
        val step = 22 * u
        var y = step / 2
        while (y < h) {
            var x = step / 2
            while (x < w) { c.drawCircle(x, y, 1.2f * u, dot); x += step }
            y += step
        }
        // Concentric HUD rings with dashed segments and ticks
        for (i in 0 until 5) {
            val r = w * (.16f + i * .085f)
            val sweep = 40f + rnd.nextFloat() * 200f
            val start = rnd.nextFloat() * 360f
            val rect = android.graphics.RectF(cx - r, cy - r, cx + r, cy + r)
            c.drawArc(rect, start, sweep, false, stroke(accent, .55f - i * .07f, (1.2f + (i % 2)) * u))
            c.drawArc(rect, start + sweep + 12f, 30f, false, stroke(accent, .25f, 4f * u))
            val ticks = 36 + i * 12
            for (k in 0 until ticks step 3) {
                val a = (k * 2 * PI / ticks).toFloat()
                val len = (if (k % 9 == 0) 9f else 4f) * u
                c.drawLine(cx + cos(a) * r, cy + sin(a) * r, cx + cos(a) * (r - len), cy + sin(a) * (r - len), stroke(accent, .22f, 1f * u))
            }
        }
        c.drawCircle(cx, cy, 6 * u, paint(accent, .9f))
        glow(c, cx, cy, 40 * u, accent, .5f)
        // Corner brackets
        val b = 26 * u
        val m = 18 * u
        val s = stroke(accent, .6f, 1.5f * u)
        for ((x, yy, dx, dy) in listOf(
            arrayOf(m, m, 1f, 1f), arrayOf(w - m, m, -1f, 1f), arrayOf(m, h - m, 1f, -1f), arrayOf(w - m, h - m, -1f, -1f),
        ).map { listOf(it[0], it[1], it[2], it[3]) }) {
            c.drawLine(x, yy, x + b * dx, yy, s)
            c.drawLine(x, yy, x, yy + b * dy, s)
        }
    }

    /** Deterministic value noise + 3-octave fbm for the painted textures (CPU, once per wallpaper). */
    private fun vnoise(x: Float, y: Float, seed: Int): Float {
        fun h(ix: Int, iy: Int): Float {
            var n = ix * 374761393 + iy * 668265263 + seed * 982451653
            n = (n xor (n ushr 13)) * 1274126177
            return ((n xor (n ushr 16)) and 0xffff) / 65535f
        }
        val ix = kotlin.math.floor(x).toInt()
        val iy = kotlin.math.floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        val ux = fx * fx * (3 - 2 * fx)
        val uy = fy * fy * (3 - 2 * fy)
        val a = h(ix, iy) + (h(ix + 1, iy) - h(ix, iy)) * ux
        val b = h(ix, iy + 1) + (h(ix + 1, iy + 1) - h(ix, iy + 1)) * ux
        return a + (b - a) * uy
    }

    private fun fbm(x: Float, y: Float, seed: Int): Float =
        vnoise(x, y, seed) * .5f + vnoise(x * 2.03f, y * 2.03f, seed + 1) * .25f + vnoise(x * 4.1f, y * 4.1f, seed + 2) * .125f

    private fun water(c: Canvas, w: Float, h: Float, u: Float, accent: Color, bg: Color, rnd: Random) {
        val deep = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h, lerp(bg, accent, .22f).toArgb(), bg.toArgb(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w, h, deep)
        val light = lerp(accent, Color.White, .55f)
        // God rays slanting down from the surface.
        repeat(9) {
            val x0 = w * (rnd.nextFloat() * 1.2f - .1f)
            val spread = w * (.04f + rnd.nextFloat() * .08f)
            val ray = Path().apply {
                moveTo(x0 - spread * .3f, 0f); lineTo(x0 + spread * .3f, 0f)
                lineTo(x0 + spread + w * .12f, h * .8f); lineTo(x0 - spread + w * .12f, h * .8f); close()
            }
            c.drawPath(ray, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h * .8f, light.copy(alpha = .10f + rnd.nextFloat() * .06f).toArgb(), 0, Shader.TileMode.CLAMP)
            })
        }
        // Caustic net: wobbly cells of bright light, strongest near the surface.
        val cells = 14
        val cw = w / cells
        for (gy in 0 until (h / cw).toInt() + 1) for (gx in 0..cells) {
            val cx = (gx + rnd.nextFloat()) * cw
            val cy = (gy + rnd.nextFloat()) * cw
            val depthFade = (1f - cy / h).coerceIn(.15f, 1f)
            val r = cw * (.35f + rnd.nextFloat() * .25f)
            val path = Path()
            for (k in 0..12) {
                val a = k / 12f * 2 * PI.toFloat()
                val rr = r * (1f + .25f * sin(a * 3 + gx + gy))
                val px = cx + cos(a) * rr
                val py = cy + sin(a) * rr * .8f
                if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            c.drawPath(path, stroke(light, .16f * depthFade, (1.1f + rnd.nextFloat()) * u))
        }
        // Bubble streams.
        repeat(6) { s ->
            val sx = w * (.1f + .8f * rnd.nextFloat())
            repeat(10) {
                val y = h * (.95f - it * .07f - rnd.nextFloat() * .03f)
                val x = sx + sin(it * 1.3f + s) * 8 * u
                val r = (1.5f + rnd.nextFloat() * 4f) * u
                c.drawCircle(x, y, r, stroke(light, .4f, 1f * u))
                c.drawCircle(x - r * .35f, y - r * .35f, r * .28f, paint(Color.White, .55f))
            }
        }
        glow(c, w * .5f, h * .15f, w * .8f, light, .10f)
    }

    private fun air(c: Canvas, w: Float, h: Float, u: Float, accent: Color, bg: Color, rnd: Random) {
        val sky = Paint().apply {
            shader = LinearGradient(0f, 0f, w, h, bg.toArgb(), lerp(bg, accent, .25f).toArgb(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w, h, sky)
        val pale = lerp(accent, Color.White, .6f)
        // Soft cloud banks: noise-shaped clusters of large translucent puffs.
        val seed = rnd.nextInt()
        repeat(260) {
            val x = rnd.nextFloat() * w
            val y = h * (.3f + rnd.nextFloat() * .6f)
            val n = fbm(x / w * 3f, y / h * 4f, seed)
            if (n < .42f) return@repeat
            val r = (30f + rnd.nextFloat() * 60f) * u
            glow(c, x, y, r, pale, (n - .42f) * .22f)
        }
        // Wind streams along a curving flow, carrying dust and a few leaves.
        repeat(34) {
            val y0 = h * (.35f + rnd.nextFloat() * .55f)
            val x0 = -w * .2f + rnd.nextFloat() * w
            val len = w * (.35f + rnd.nextFloat() * .6f)
            val bend = (14f + rnd.nextFloat() * 40f) * u
            val path = Path().apply {
                moveTo(x0, y0)
                cubicTo(x0 + len * .3f, y0 - bend, x0 + len * .6f, y0 + bend, x0 + len, y0 - bend * .3f)
            }
            val p = stroke(pale, .3f, (.8f + rnd.nextFloat() * 1.6f) * u).apply {
                shader = LinearGradient(x0, 0f, x0 + len, 0f, intArrayOf(0, pale.copy(alpha = .3f).toArgb(), 0), null, Shader.TileMode.CLAMP)
            }
            c.drawPath(path, p)
        }
        repeat(70) { c.drawCircle(rnd.nextFloat() * w, h * (.35f + rnd.nextFloat() * .55f), 1.2f * u, paint(Color.White, .35f)) }
        repeat(9) {
            val x = rnd.nextFloat() * w
            val y = h * (.4f + rnd.nextFloat() * .45f)
            c.save(); c.rotate(rnd.nextFloat() * 360f, x, y)
            c.drawOval(x - 6 * u, y - 2.4f * u, x + 6 * u, y + 2.4f * u, paint(pale, .55f))
            c.restore()
        }
    }

    private fun fire(c: Canvas, w: Float, h: Float, u: Float, accent: Color, bg: Color, rnd: Random) {
        val heat = Paint().apply {
            shader = LinearGradient(
                0f, h * .4f, 0f, h,
                intArrayOf(bg.toArgb(), lerp(bg, accent, .35f).toArgb(), lerp(accent, Color(0xFFFFC107), .3f).toArgb()),
                floatArrayOf(0f, .7f, 1f), Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, h * .4f, w, h, heat)
        // Flame tongues: layered noisy curves, deep red at the back to a hot core in front.
        val seed = rnd.nextInt()
        val layers = listOf(
            Triple(lerp(Color(0xFF7A0A00), accent, .4f), .30f, .55f),
            Triple(accent, .24f, .7f),
            Triple(Color(0xFFFFB300), .17f, .75f),
            Triple(Color(0xFFFFF3C4), .09f, .8f),
        )
        for ((li, layer) in layers.withIndex()) {
            val (col, height, alpha) = layer
            val path = Path().apply {
                moveTo(0f, h)
                var x = 0f
                while (x <= w + 6) {
                    val n = fbm(x / w * 6f + li * 3f, li * 1.7f, seed)
                    val tongue = (sin(x / w * 2 * PI.toFloat() * (3f + li) + li) * .5f + .5f)
                    lineTo(x, h - h * height * (.35f + .9f * n * tongue))
                    x += 6f
                }
                lineTo(w, h); close()
            }
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, h * (1f - height * 1.25f), 0f, h, 0, col.copy(alpha = alpha).toArgb(), Shader.TileMode.CLAMP)
            })
        }
        glow(c, w / 2f, h * .98f, w * .9f, Color(0xFFFFC107), .25f)
        // Smoke wisps above, embers with short trails rising through.
        repeat(18) {
            val x = rnd.nextFloat() * w
            val y = h * (.45f + rnd.nextFloat() * .2f)
            glow(c, x, y, (40f + rnd.nextFloat() * 50f) * u, Color(0xFF8A8A8A), .05f)
        }
        val hot = Color(0xFFFFE082)
        repeat(120) {
            val life = rnd.nextFloat()
            val x = rnd.nextFloat() * w
            val y = h * (.95f - life * .5f)
            val r = (1f + rnd.nextFloat() * 2.6f) * u * (1f - life * .5f)
            val col = lerp(hot, accent, life)
            c.drawLine(x, y, x - 3 * u, y + 10 * u * (1f - life), stroke(col, .45f * (1f - life), r))
            glow(c, x, y, r * 4f, col, .22f * (1f - life))
            c.drawCircle(x, y, r, paint(col, 1f - life * .8f))
        }
    }

    private fun ice(c: Canvas, w: Float, h: Float, u: Float, accent: Color, bg: Color, rnd: Random) {
        val cold = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h, bg.toArgb(), lerp(bg, accent, .25f).toArgb(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w, h, cold)
        val frost = lerp(accent, Color.White, .7f)
        // Frost creeping in from every edge: branching dendrites (each branch spawns thinner twigs).
        fun dendrite(x: Float, y: Float, angle: Float, len: Float, width: Float, depth: Int) {
            if (depth == 0 || len < 4 * u) return
            val x2 = x + cos(angle) * len
            val y2 = y + sin(angle) * len
            c.drawLine(x, y, x2, y2, stroke(frost, .18f + depth * .06f, width))
            val spread = .5f + rnd.nextFloat() * .35f
            dendrite(x2, y2, angle + spread, len * .62f, width * .7f, depth - 1)
            dendrite(x2, y2, angle - spread, len * .62f, width * .7f, depth - 1)
            if (rnd.nextFloat() < .5f) dendrite(x2, y2, angle, len * .7f, width * .75f, depth - 1)
        }
        repeat(46) {
            when (rnd.nextInt(4)) {
                0 -> dendrite(rnd.nextFloat() * w, 0f, PI.toFloat() / 2 + (rnd.nextFloat() - .5f), (24f + rnd.nextFloat() * 40f) * u, 1.6f * u, 4)
                1 -> dendrite(rnd.nextFloat() * w, h, -PI.toFloat() / 2 + (rnd.nextFloat() - .5f), (24f + rnd.nextFloat() * 40f) * u, 1.6f * u, 4)
                2 -> dendrite(0f, rnd.nextFloat() * h, (rnd.nextFloat() - .5f), (24f + rnd.nextFloat() * 40f) * u, 1.6f * u, 4)
                else -> dendrite(w, rnd.nextFloat() * h, PI.toFloat() + (rnd.nextFloat() - .5f), (24f + rnd.nextFloat() * 40f) * u, 1.6f * u, 4)
            }
        }
        for ((x, y) in listOf(0f to 0f, w to 0f, 0f to h, w to h)) glow(c, x, y, w * .5f, frost, .2f)
        // Drifting mist bands.
        repeat(5) {
            val y = h * (.4f + rnd.nextFloat() * .45f)
            c.drawRect(0f, y - 40 * u, w, y + 40 * u, Paint().apply {
                shader = LinearGradient(0f, y - 40 * u, 0f, y + 40 * u, intArrayOf(0, frost.copy(alpha = .07f).toArgb(), 0), null, Shader.TileMode.CLAMP)
            })
        }
        // Glints and depth-layered snow.
        repeat(40) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h
            val r = (3f + rnd.nextFloat() * 5f) * u
            c.drawLine(x - r, y, x + r, y, stroke(Color.White, .7f, .9f * u))
            c.drawLine(x, y - r, x, y + r, stroke(Color.White, .7f, .9f * u))
        }
        repeat(110) {
            val x = rnd.nextFloat() * w
            val y = h * (.3f + rnd.nextFloat() * .62f)
            val depth = rnd.nextInt(3)
            when (depth) {
                0 -> c.drawCircle(x, y, .9f * u, paint(Color.White, .35f))
                1 -> c.drawCircle(x, y, 1.8f * u, paint(Color.White, .6f))
                else -> {
                    val r = (5f + rnd.nextFloat() * 5f) * u
                    glow(c, x, y, r * 1.6f, frost, .25f)
                    val rot = rnd.nextFloat() * PI.toFloat()
                    for (k in 0 until 3) {
                        val ang = rot + k * PI.toFloat() / 3f
                        c.drawLine(x - cos(ang) * r, y - sin(ang) * r, x + cos(ang) * r, y + sin(ang) * r, stroke(frost, .7f, 1.1f * u))
                    }
                }
            }
        }
    }

    private fun matrix(c: Canvas, w: Float, h: Float, u: Float, accent: Color, bg: Color, rnd: Random) {
        val glyphs = "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜﾝ0123456789"
        val size = 15f * u
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = size
            textAlign = Paint.Align.CENTER
        }
        val col = 18f * u
        val rows = (h / size).toInt() + 1
        var x = col / 2
        while (x < w) {
            val head = rnd.nextInt(rows)
            val trail = 8 + rnd.nextInt(18)
            for (k in 0 until trail) {
                val row = head - k
                if (row < 0) break
                val y = row * size + size
                val a = if (k == 0) .95f else (.5f * (1f - k.toFloat() / trail))
                text.color = (if (k == 0) lerp(accent, Color.White, .7f) else accent).copy(alpha = a).toArgb()
                c.drawText(glyphs[rnd.nextInt(glyphs.length)].toString(), x, y, text)
            }
            // Faint scattered residue
            repeat(4) {
                text.color = accent.copy(alpha = .08f).toArgb()
                c.drawText(glyphs[rnd.nextInt(glyphs.length)].toString(), x, rnd.nextInt(rows) * size + size, text)
            }
            x += col
        }
        glow(c, w / 2f, h * .6f, w * .8f, accent, .10f)
    }

    /**
     * Occasion art drawn with the same painters as the live backdrop: the flag glowing across the
     * bottom 55% (fading up into the calm top), or New Year fireworks over a city skyline.
     */
    private fun occasion(c: Canvas, w: Float, h: Float, unit: Float, theme: ArcTheme) {
        val density = androidx.compose.ui.unit.Density(unit)
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
            density, androidx.compose.ui.unit.LayoutDirection.Ltr,
            androidx.compose.ui.graphics.Canvas(c), androidx.compose.ui.geometry.Size(w, h),
        ) {
            when (val occ = theme.occasion) {
                is Occasion.Flag -> {
                    val top = h * .45f
                    translate(0f, top) { drawFlag(occ.code, w, h - top) }
                    // Fade the flag's upper edge into the background so it reads as a glow, not a cut.
                    drawRect(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(theme.bg, theme.bg.copy(alpha = .55f), theme.bg.copy(alpha = .15f)),
                            startY = top, endY = top + (h - top) * .45f,
                        ),
                        androidx.compose.ui.geometry.Offset(0f, top), androidx.compose.ui.geometry.Size(w, (h - top) * .45f),
                    )
                    drawRect(theme.bg.copy(alpha = .25f), androidx.compose.ui.geometry.Offset(0f, top), androidx.compose.ui.geometry.Size(w, h - top))
                }
                Occasion.NewYear -> {
                    drawRect(
                        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(theme.bg, Color(0xFF0B1638)), startY = 0f, endY = h),
                    )
                    // Three bursts frozen mid-bloom (a still from the live schedule).
                    for (s in listOf(1.9f, 4.4f, 6.9f)) drawFireworks(s, w, h * .8f, theme.accent, scale = 1.2f)
                    drawPath(skylinePath(w, h, unit), Color(0xFF02040C))
                }
                null -> Unit
            }
        }
    }

}
