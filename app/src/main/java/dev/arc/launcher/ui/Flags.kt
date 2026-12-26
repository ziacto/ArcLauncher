package dev.arc.launcher.ui

import android.content.Context
import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.telephony.TelephonyManager
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.FutureTask
import kotlin.math.roundToInt

/**
 * Every country ARC has a flag theme for: the 12 drawn in code ([drawFlag]) plus flag-icons
 * (MIT, vendor/flag-icons) rasterised by tools/build_flags.py into assets/flags. The catalogue is
 * the key set of assets/flags/palette.json, so adding a country is only a matter of re-running it.
 */
object FlagCatalog {
    /** Drawn (and partly animated) in Occasions.kt; no raster is bundled for these. */
    val HandDrawn = setOf("AE", "SA", "PK", "IN", "EG", "JO", "PH", "GB", "US", "TR", "DE", "FR")

    @Volatile private var palettes: Map<String, List<Color>> = emptyMap()
    @Volatile private var pending: FutureTask<Map<String, List<Color>>>? = null

    /** ISO 3166-1 alpha-2 codes (plus EU and XK), alphabetical. Empty until [init] or [load]. */
    val codes: List<String> get() = all().keys.toList()

    /** Starts parsing palette.json on a background thread; the first reader waits for it only if it gets there first. */
    fun init(context: Context) {
        if (palettes.isNotEmpty() || pending != null) return
        val assets = context.applicationContext.assets
        val task = FutureTask {
            runCatching { assets.open("flags/palette.json").bufferedReader().use { parsePalette(it.readText()) } }.getOrDefault(emptyMap())
        }
        pending = task
        Thread(task, "flag-palette").start()
    }

    private fun all(): Map<String, List<Color>> {
        if (palettes.isEmpty()) pending?.let { task ->
            palettes = runCatching { task.get() }.getOrDefault(emptyMap())
            pending = null
        }
        return palettes
    }

    /** Loads palette.json text; unit tests read it straight from src/main/assets. */
    fun load(json: String) { palettes = parsePalette(json) }

    /**
     * The generated file is a flat `{"CC":["#RRGGBB",…],…}`; a regex keeps this free of org.json so
     * plain JVM tests can use it.
     */
    fun parsePalette(json: String): Map<String, List<Color>> =
        Regex("\"([A-Z]{2})\"\\s*:\\s*\\[([^\\]]*)]").findAll(json).associate { m ->
            m.groupValues[1] to Regex("#([0-9A-Fa-f]{6})").findAll(m.groupValues[2])
                .map { Color(0xFF000000 or it.groupValues[1].toLong(16)) }.toList()
        }.toSortedMap()

    /** The flag's main colours, largest area first (up to 4). Empty for unknown codes. */
    fun palette(code: String): List<Color> = all()[code].orEmpty()

    fun isRaster(code: String) = code !in HandDrawn

    /** Country name in the phone's language; ICU knows nearly all, the rest get a fixed English name. */
    fun name(code: String, locale: Locale = Locale.getDefault()): String {
        val shown = Locale("", code).getDisplayCountry(locale)
        if (shown.isNotBlank() && !shown.equals(code, ignoreCase = true)) return shown
        return when (code) {
            "EU" -> "European Union"
            "XK" -> "Kosovo"
            else -> code
        }
    }

    /** Case- and accent-insensitive match on the localized name, the English name or the code. */
    fun matches(code: String, query: String): Boolean {
        val q = fold(query.trim())
        if (q.isEmpty()) return true
        return code.equals(q, ignoreCase = true) || fold(name(code)).contains(q) || fold(name(code, Locale.ENGLISH)).contains(q)
    }

    private fun fold(s: String) =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    /**
     * The phone's own country, for the picker's "Suggested" row: the network or SIM country
     * (readable without any permission), else the locale's region.
     */
    fun suggested(context: Context): String? {
        val tm = runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull()
        val candidates = listOfNotNull(
            runCatching { tm?.networkCountryIso }.getOrNull(),
            runCatching { tm?.simCountryIso }.getOrNull(),
            Locale.getDefault().country,
        )
        return candidates.map { it.uppercase(Locale.ROOT) }.firstOrNull { it in palettes }
    }
}

/**
 * Decoded flag rasters. Full-size images (640×480, ~1.2 MB each) back the home backdrop and lock
 * art; quarter-size thumbnails back the pickers. Both are LRU-cached; decode happens off the main
 * thread via [rememberFlagArt], and the synchronous path in [drawFlag] then finds them cached.
 */
object FlagArt {
    private const val THUMB_SAMPLE = 4
    @Volatile private var assets: AssetManager? = null
    private val full = LruCache<String, ImageBitmap>(4)
    private val thumbs = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun init(context: Context) {
        if (assets == null) assets = context.applicationContext.assets
        FlagCatalog.init(context)
    }

    fun cached(code: String, thumb: Boolean): ImageBitmap? = (if (thumb) thumbs else full)[code]

    /** Memory pressure: drop decoded rasters; they decode again on demand. */
    fun trim() {
        full.evictAll()
        thumbs.evictAll()
    }

    /** Decodes (or returns cached) artwork; null for hand-drawn or unknown codes. Safe on any thread. */
    fun get(code: String, thumb: Boolean = false): ImageBitmap? {
        if (!FlagCatalog.isRaster(code)) return null
        val cache = if (thumb) thumbs else full
        cache[code]?.let { return it }
        val am = assets ?: return null
        val opts = BitmapFactory.Options().apply { if (thumb) inSampleSize = THUMB_SAMPLE }
        val bmp = runCatching { am.open("flags/${code.lowercase(Locale.ROOT)}.webp").use { BitmapFactory.decodeStream(it, null, opts) } }
            .getOrNull() ?: return null
        return bmp.asImageBitmap().also { cache.put(code, it) }
    }
}

/** A flag raster for [code], decoded off the main thread; null while loading (or for hand-drawn flags). */
@Composable
fun rememberFlagArt(code: String, thumb: Boolean): ImageBitmap? {
    if (!FlagCatalog.isRaster(code)) return null
    val ctx = LocalContext.current
    return produceState(FlagArt.cached(code, thumb), code, thumb) {
        if (value == null) value = withContext(Dispatchers.IO) { FlagArt.init(ctx); FlagArt.get(code, thumb) }
    }.value
}

/** How far a raster flag may be stretched to fill an odd-shaped box before it is cropped instead. */
private const val MAX_FLAG_STRETCH = 1.25f

/**
 * Draws a raster flag into a [w]×[h] box at the origin. Close aspect ratios stretch (like the
 * hand-drawn stripes do); a tall phone screen stretches up to [MAX_FLAG_STRETCH] and then crops the
 * sides around the centre, so emblems stay recognisable instead of becoming slivers.
 */
fun DrawScope.drawFlagImage(img: ImageBitmap, w: Float, h: Float, alpha: Float = 1f) {
    if (w <= 0f || h <= 0f) return
    val fa = img.width.toFloat() / img.height
    val ba = w / h
    val srcA = if (fa > ba) minOf(fa, ba * MAX_FLAG_STRETCH) else maxOf(fa, ba / MAX_FLAG_STRETCH)
    val (sw, sh) = if (srcA < fa) (img.height * srcA).roundToInt() to img.height else img.width to (img.width / srcA).roundToInt()
    drawImage(
        img,
        IntOffset((img.width - sw) / 2, (img.height - sh) / 2), IntSize(sw, sh),
        IntOffset.Zero, IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
        alpha = alpha, filterQuality = FilterQuality.Medium,
    )
}

/** Placeholder while a flag decodes, or when its artwork is missing: its palette as stripes. */
internal fun DrawScope.drawPaletteStripes(code: String, w: Float, h: Float) {
    val cols = FlagCatalog.palette(code).ifEmpty { listOf(Color.DarkGray) }
    val sh = h / cols.size
    cols.forEachIndexed { i, c -> drawRect(c, Offset(0f, i * sh), androidx.compose.ui.geometry.Size(w, sh + 1f)) }
}
