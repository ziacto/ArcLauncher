package dev.arc.launcher.data

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.ArcTheme
import dev.arc.launcher.ui.theme.Element
import dev.arc.launcher.ui.theme.FLAG_THEME_BASE
import dev.arc.launcher.ui.theme.flagCodeOf
import dev.arc.launcher.ui.theme.flagThemeFor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A user-made theme. [id] ≥ [CustomThemes.BASE_ID] so it never collides with built-in Accents indices. */
data class CustomTheme(
    val id: Int,
    val name: String,
    val accent: Int,
    val secondary: Int,
    val bg: Int,
    val element: Element = Element.None,
    /** 0 = no glass … 1.5 = strong; applied as the glass switch (on above 0.05). */
    val glass: Float = 1f,
    val iconStyle: Int = 0,
) {
    fun toArcTheme() = ArcTheme(
        name = name.uppercase(),
        accent = Color(accent),
        element = element,
        bg = Color(bg),
        glyph = "✦",
        secondary = Color(secondary),
    )
}

/** Resolves a theme index from prefs: built-ins by position, custom themes by id (≥ 1000), countries by code (≥ 100000). */
fun themeFor(index: Int): ArcTheme = when {
    index >= FLAG_THEME_BASE -> flagCodeOf(index)?.let(::flagThemeFor) ?: Accents[0]
    index >= CustomThemes.BASE_ID -> CustomThemes.get(index)?.toArcTheme() ?: Accents[0]
    else -> Accents.getOrElse(index) { Accents[0] }
}

object CustomThemes {
    const val BASE_ID = 1000
    const val MAX = 12
    private const val PREFIX = "ARC1:"
    /** Elements a custom theme may use (occasion art is reserved for the built-in occasions). */
    val elements = listOf(Element.None, Element.Water, Element.Air, Element.Fire, Element.Ice, Element.Matrix)

    private var sp: SharedPreferences? = null
    private val _themes = MutableStateFlow<List<CustomTheme>>(emptyList())
    val themes: StateFlow<List<CustomTheme>> = _themes

    fun init(context: Context) {
        if (sp != null) return
        val prefs = context.applicationContext.getSharedPreferences("arc_custom_themes", Context.MODE_PRIVATE)
        sp = prefs
        _themes.value = prefs.getString("themes", null)?.let { text ->
            runCatching {
                val arr = JSONArray(text)
                List(arr.length()) { fromJson(arr.getJSONObject(it), arr.getJSONObject(it).optInt("id", -1)) }.filterNotNull()
            }.getOrNull()
        }.orEmpty()
    }

    fun get(id: Int): CustomTheme? = _themes.value.firstOrNull { it.id == id }

    /** Saves (insert or update); returns the stored theme, or null when the 12-theme limit is reached. */
    fun save(theme: CustomTheme): CustomTheme? {
        val list = _themes.value
        val stored = if (list.any { it.id == theme.id }) theme else {
            if (list.size >= MAX) return null
            theme.copy(id = (list.maxOfOrNull { it.id } ?: (BASE_ID - 1)) + 1)
        }
        persist(list.filterNot { it.id == stored.id } + stored)
        return stored
    }

    fun delete(id: Int) = persist(_themes.value.filterNot { it.id == id })

    private fun persist(list: List<CustomTheme>) {
        val sorted = list.sortedBy { it.id }
        _themes.value = sorted
        sp?.edit { putString("themes", JSONArray(sorted.map { toJson(it).put("id", it.id) }).toString()) }
    }

    // --- Share codes ---------------------------------------------------------------------

    fun encode(theme: CustomTheme): String {
        val bytes = toJson(theme).toString().toByteArray(Charsets.UTF_8)
        return PREFIX + Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** Parses a share code; garbage, unknown versions or bad fields fail with a readable message. */
    fun decode(code: String): Result<CustomTheme> = runCatching {
        val trimmed = code.trim()
        require(trimmed.startsWith(PREFIX)) { "Not an ARC theme code" }
        val json = runCatching {
            JSONObject(String(Base64.decode(trimmed.removePrefix(PREFIX), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8))
        }.getOrElse { throw IllegalArgumentException("This theme code is damaged") }
        fromJson(json, id = 0) ?: throw IllegalArgumentException("This theme code is missing colours")
    }

    private fun toJson(t: CustomTheme) = JSONObject()
        .put("v", 1)
        .put("n", t.name)
        .put("a", hex(t.accent))
        .put("s", hex(t.secondary))
        .put("b", hex(t.bg))
        .put("e", t.element.name)
        .put("g", t.glass.toDouble())
        .put("i", t.iconStyle)

    private fun fromJson(o: JSONObject, id: Int): CustomTheme? {
        if (o.optInt("v", 1) != 1) return null
        val accent = parseHex(o.optString("a")) ?: return null
        val bg = parseHex(o.optString("b")) ?: return null
        val name = o.optString("n").filter { !it.isISOControl() }.trim().take(18).ifEmpty { "MY THEME" }
        return CustomTheme(
            id = id,
            name = name,
            accent = accent,
            secondary = parseHex(o.optString("s")) ?: accent,
            bg = darken(bg),
            element = elements.firstOrNull { it.name == o.optString("e") } ?: Element.None,
            glass = o.optDouble("g", 1.0).toFloat().takeIf { !it.isNaN() }?.coerceIn(0f, 1.5f) ?: 1f,
            iconStyle = o.optInt("i", 0).coerceIn(0, 5),
        )
    }

    fun hex(argb: Int) = "#%06X".format(argb and 0xFFFFFF)

    fun parseHex(text: String): Int? {
        val s = text.trim().removePrefix("#")
        if (s.length != 6 || !s.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return (0xFF000000.toInt()) or s.toInt(16)
    }

    /** Backgrounds stay dark so the HUD's light text keeps its contrast; brighter picks are pulled down. */
    fun darken(argb: Int): Int {
        val c = Color(argb)
        val lum = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
        if (lum <= 0.12f) return argb or 0xFF000000.toInt()
        val k = 0.12f / lum
        return Color(c.red * k, c.green * k, c.blue * k).toArgb()
    }

    // --- QR ----------------------------------------------------------------------------

    fun qrMatrix(text: String, size: Int = 512): BitMatrix =
        QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, size, size,
            mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
        )

    fun qrBitmap(text: String, size: Int = 512, ink: Int = android.graphics.Color.BLACK, paper: Int = android.graphics.Color.WHITE): Bitmap {
        val m = qrMatrix(text, size)
        val pixels = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) ink else paper }
        return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888)
    }
}
