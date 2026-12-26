package dev.arc.launcher.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class BoolPref(private val sp: SharedPreferences, private val key: String, private val default: Boolean) {
    private val state = MutableStateFlow(sp.getBoolean(key, default))
    val flow: StateFlow<Boolean> = state
    val value get() = state.value

    fun set(v: Boolean) {
        state.value = v
        sp.edit { putBoolean(key, v) }
    }

    fun reload() {
        state.value = sp.getBoolean(key, default)
    }
}

/** An Int setting limited to [range]; out-of-range stored values (old builds, hand-edited imports) read as [default]. */
class IntPref(private val sp: SharedPreferences, private val key: String, private val default: Int, private val range: IntRange) {
    private val state = MutableStateFlow(read())
    val flow: StateFlow<Int> = state
    val value get() = state.value

    private fun read() = sp.getInt(key, default).takeIf { it in range } ?: default

    fun set(v: Int) {
        if (v !in range) return
        state.value = v
        sp.edit { putInt(key, v) }
    }

    fun reload() {
        state.value = read()
    }
}

/**
 * Colour palette settings (ui/theme/Palettes.kt). One instance per prefs store, so ArcApp and the PalettePicker
 * (which has no view model) share the same flows. Defaults (no palette, dark, no wallpaper match) are today's look.
 */
class PalettePrefs private constructor(internal val sp: SharedPreferences) {
    /** Index into Palettes, or -1 to use the theme's own colours. */
    val palette = IntPref(sp, "palette", -1, -1..63)
    /** 0 dark, 1 light, 2 AMOLED (PaletteMode.ordinal). */
    val mode = IntPref(sp, "palette_mode", 0, 0..2)
    val matchWallpaper = BoolPref(sp, "palette_wallpaper", false)

    fun reload() {
        palette.reload()
        mode.reload()
        matchWallpaper.reload()
    }

    companion object {
        @Volatile private var shared: PalettePrefs? = null

        fun get(context: Context): PalettePrefs {
            val sp = context.getSharedPreferences("arc_prefs", Context.MODE_PRIVATE)
            shared?.let { if (it.sp === sp) return it }
            return synchronized(this) {
                shared?.takeIf { it.sp === sp } ?: PalettePrefs(sp).also { shared = it }
            }
        }
    }
}

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("arc_prefs", Context.MODE_PRIVATE)

    /** Colour palette, mode (dark / light / AMOLED) and match-wallpaper. */
    val palettes: PalettePrefs = PalettePrefs.get(context)

    private val _accent = MutableStateFlow(sp.getInt("accent", 0))
    val accent: StateFlow<Int> = _accent

    private val _favorites = MutableStateFlow(
        sp.getString("favorites", "").orEmpty().split('\n').filter { it.isNotBlank() }
    )
    val favorites: StateFlow<List<String>> = _favorites

    private val _hidden = MutableStateFlow(sp.getStringSet("hidden", emptySet()).orEmpty().toSet())
    val hidden: StateFlow<Set<String>> = _hidden

    /** See IconStyle; migrates the old neon_icons toggle to style 1. */
    private val _iconStyle = MutableStateFlow(sp.getInt("icon_style", if (sp.getBoolean("neon_icons", false)) 1 else 0))
    val iconStyle: StateFlow<Int> = _iconStyle

    fun setIconStyle(style: Int) {
        if (style !in 0..5) return
        _iconStyle.value = style
        sp.edit { putInt("icon_style", style) }
    }

    val showLabels = BoolPref(sp, "show_labels", true)
    val haptics = BoolPref(sp, "haptics", true)
    val doubleTapLock = BoolPref(sp, "double_tap_lock", false)
    val ambient = BoolPref(sp, "ambient", true)
    val autoLaunch = BoolPref(sp, "auto_launch", false)
    val glass = BoolPref(sp, "glass", true)
    val onboarded = BoolPref(sp, "onboarded", false)
    val compact = BoolPref(sp, "compact", false)
    val matchLockScreen = BoolPref(sp, "match_lock", false)
    val matchHomeWallpaper = BoolPref(sp, "match_home_wp", false)
    val bootSequence = BoolPref(sp, "boot_sequence", true)

    // ARC + RAIL style (see ArcStyle). Every default is today's look, so nothing moves until the user picks.
    val arcSweep = IntPref(sp, "arc_sweep", ArcStyleIds.SWEEP_CLASSIC, 0..2)
    val arcLeftHanded = BoolPref(sp, "arc_left_handed", false)
    /** Comfortable / classic only: compact is the shared [compact] switch, so Bubble cloud and the agent keep using it. */
    val arcDensity = IntPref(sp, "arc_density", ArcStyleIds.DENSITY_CLASSIC, 0..2)
    val arcDialCompact = BoolPref(sp, "arc_dial_compact", false)

    /** Density as the ARC STYLE picker shows it: the compact switch wins, otherwise the stored comfortable/classic choice. */
    fun arcDensityOf(stored: Int, compact: Boolean) =
        if (compact) ArcStyleIds.DENSITY_COMPACT else if (stored == ArcStyleIds.DENSITY_COMPACT) ArcStyleIds.DENSITY_CLASSIC else stored

    fun setArcDensity(d: Int) {
        if (d !in 0..2) return
        compact.set(d == ArcStyleIds.DENSITY_COMPACT)
        if (d != ArcStyleIds.DENSITY_COMPACT) arcDensity.set(d)
    }

    /** 0 = arc + rail, 1 = bubble cloud, 4 terminal, 5 orbit, 6 retro deck, 7 dot matrix (shown as SIMPLE). */
    // Orbit (2) and Helix (3) were removed; anyone who had them lands on Arc.
    private val _layout = MutableStateFlow(sp.getInt("layout", 0).takeIf { it in LAYOUT_IDS } ?: 0)
    val layout: StateFlow<Int> = _layout

    fun setLayout(index: Int) {
        if (index !in LAYOUT_IDS) return
        _layout.value = index
        sp.edit { putInt("layout", index) }
    }

    fun setAccent(index: Int) {
        _accent.value = index
        sp.edit { putInt("accent", index) }
    }

    fun toggleFavorite(key: String) = saveFavorites(
        _favorites.value.toMutableList().apply { if (!remove(key)) add(key) }
    )

    fun moveFavorite(key: String, delta: Int) {
        val list = _favorites.value.toMutableList()
        val from = list.indexOf(key)
        val to = from + delta
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        saveFavorites(list)
    }

    fun setHidden(key: String, hide: Boolean) {
        val set = if (hide) _hidden.value + key else _hidden.value - key
        _hidden.value = set
        sp.edit { putStringSet("hidden", set) }
        if (hide && key in _favorites.value) toggleFavorite(key)
    }

    /** Ordered widget ids: "hud:<kind>" for built-ins, "aw:<appWidgetId>" for hosted Android widgets. */
    private val _widgets = MutableStateFlow(
        if (sp.contains("widgets")) sp.getString("widgets", "").orEmpty().split('\n').filter { it.isNotBlank() }
        else listOf("hud:nowplaying", "hud:system", "hud:event")
    )
    val widgets: StateFlow<List<String>> = _widgets

    fun addWidget(id: String) {
        if (id !in _widgets.value) saveWidgets(_widgets.value + id)
    }

    fun removeWidget(id: String) = saveWidgets(_widgets.value - id)

    fun moveWidget(id: String, delta: Int) {
        val list = _widgets.value.toMutableList()
        val from = list.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        saveWidgets(list)
    }

    private fun saveWidgets(list: List<String>) {
        _widgets.value = list
        sp.edit { putString("widgets", list.joinToString("\n")) }
    }

    private val _note = MutableStateFlow(sp.getString("note", "").orEmpty())
    val note: StateFlow<String> = _note

    fun setNote(text: String) {
        _note.value = text
        sp.edit { putString("note", text) }
    }

    private val _worldZones = MutableStateFlow(
        sp.getString("world_zones", null)?.split(',')?.filter { it.isNotBlank() }
            ?: listOf("Europe/London", "Asia/Dubai", "Asia/Tokyo")
    )
    val worldZones: StateFlow<List<String>> = _worldZones

    fun setWorldZones(zones: List<String>) {
        _worldZones.value = zones
        sp.edit { putString("world_zones", zones.joinToString(",")) }
    }

    /** Launch history per app key; feeds MOST USED and RECENT on the arc. */
    private val _usage = MutableStateFlow(parseUsage(sp.getString("usage", "").orEmpty()))
    val usage: StateFlow<Map<String, Usage>> = _usage

    fun recordLaunch(key: String) {
        val old = _usage.value[key]
        val map = (_usage.value + (key to Usage((old?.count ?: 0) + 1, System.currentTimeMillis())))
            .entries.sortedByDescending { it.value.last }.take(200).associate { it.key to it.value }
        _usage.value = map
        sp.edit { putString("usage", map.entries.joinToString("\n") { "${it.key}\t${it.value.count}\t${it.value.last}" }) }
    }

    /** Raw store, for settings export/import (see [SetupBackup]). */
    internal val raw: SharedPreferences get() = sp

    /** Re-reads every value after an import rewrote the store underneath us. */
    fun reload() {
        _accent.value = sp.getInt("accent", 0)
        _favorites.value = sp.getString("favorites", "").orEmpty().split('\n').filter { it.isNotBlank() }
        _hidden.value = sp.getStringSet("hidden", emptySet()).orEmpty().toSet()
        _iconStyle.value = sp.getInt("icon_style", 0)
        listOf(showLabels, haptics, doubleTapLock, ambient, autoLaunch, glass, onboarded, compact, matchLockScreen, matchHomeWallpaper, bootSequence, arcLeftHanded, arcDialCompact)
            .forEach { it.reload() }
        arcSweep.reload()
        arcDensity.reload()
        palettes.reload()
        _layout.value = sp.getInt("layout", 0).takeIf { it in LAYOUT_IDS } ?: 0
        _widgets.value = sp.getString("widgets", "").orEmpty().split('\n').filter { it.isNotBlank() }
        _note.value = sp.getString("note", "").orEmpty()
        sp.getString("world_zones", null)?.split(',')?.filter { it.isNotBlank() }?.let { _worldZones.value = it }
        _usage.value = parseUsage(sp.getString("usage", "").orEmpty())
    }

    private fun saveFavorites(list: List<String>) {
        _favorites.value = list
        sp.edit { putString("favorites", list.joinToString("\n")) }
    }
}

private val LAYOUT_IDS = setOf(0, 1, 4, 5, 6, 7)

/** Stored values of the ARC STYLE options; ui/home/ArcStyle reads them. */
object ArcStyleIds {
    const val SWEEP_TIGHT = 0
    const val SWEEP_CLASSIC = 1
    const val SWEEP_WIDE = 2
    const val DENSITY_COMFORTABLE = 0
    const val DENSITY_CLASSIC = 1
    const val DENSITY_COMPACT = 2
}

data class Usage(val count: Int, val last: Long)

private fun parseUsage(raw: String): Map<String, Usage> = raw.split('\n').mapNotNull { line ->
    val parts = line.split('\t')
    if (parts.size != 3) return@mapNotNull null
    val count = parts[1].toIntOrNull() ?: return@mapNotNull null
    val last = parts[2].toLongOrNull() ?: return@mapNotNull null
    parts[0] to Usage(count, last)
}.toMap()
