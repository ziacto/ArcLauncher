package dev.arc.launcher.data.agent

import dev.arc.launcher.data.ai.LauncherTools
import dev.arc.launcher.data.ai.ToolCall
import dev.arc.launcher.data.ai.ToolResult
import dev.arc.launcher.data.ai.ToolSpec
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/**
 * What ARC itself exposes to the Muse and the agent: fast, exact launcher control without scraping
 * ARC's own screen. MainViewModel registers the implementation ([VmLauncherSink]) on start, so the
 * tools work whichever layout is showing.
 */
interface LauncherCommandSink {
    /** (id, display name) pairs. */
    fun layouts(): List<Pair<Int, String>>
    fun setLayout(id: Int)
    fun themes(): List<Pair<Int, String>>
    fun setTheme(index: Int)
    fun iconStyles(): List<Pair<Int, String>>
    fun setIconStyle(id: Int)
    /** Returns the new state, or null for an unknown switch. [on] null = flip. */
    fun toggle(name: String, on: Boolean?): Boolean?
    fun openPanel(panel: String): Boolean
    /** Scrolls the Arc to an app or letter; returns what it showed, or null. */
    fun scrollArcTo(query: String): String?
    /** Returns the matched app's label, or null. */
    fun pin(appName: String, pin: Boolean): String?
    fun hide(appName: String): String?
    fun addWidget(kind: String): Boolean
    fun focusMode(on: Boolean)
    /** Starts a focus session; returns its actual length in minutes. */
    fun startFocusTimer(minutes: Int): Int
    fun homeScreenApps(): List<String>
    fun currentLayout(): String
}

object LauncherCommands {
    @Volatile var sink: LauncherCommandSink? = null

    val panels = listOf("style", "widgets", "signals", "settings", "search", "focus", "gestures", "ai")
    val toggles = listOf("glass", "ambient", "haptics", "labels", "compact")
    val widgetKinds = mapOf(
        "now playing" to "hud:nowplaying", "music" to "hud:nowplaying", "event" to "hud:event", "calendar" to "hud:event",
        "system" to "hud:system", "battery" to "hud:system", "world clock" to "hud:worldclock", "clock" to "hud:worldclock",
        "note" to "hud:note",
    )

    /** Common ways people say a theme/layout, mapped to the display name. */
    private val aliases = mapOf(
        "arc" to "arc + rail", "rail" to "arc + rail", "default" to "arc + rail", "bubble" to "bubble cloud", "bubbles" to "bubble cloud",
        "honeycomb" to "bubble cloud", "dot" to "dot matrix", "dots" to "dot matrix", "nothing" to "dot matrix",
        "retro" to "retro deck", "dumb phone" to "retro deck", "pixel" to "retro deck", "console" to "terminal", "cli" to "terminal",
        "emirates" to "uae", "dubai" to "uae", "america" to "usa", "united states" to "usa", "us" to "usa",
        "britain" to "uk", "england" to "uk", "united kingdom" to "uk", "turkey" to "türkiye", "turkiye" to "türkiye",
        "saudi" to "saudi arabia", "ksa" to "saudi arabia", "new years" to "new year", "fireworks" to "new year",
        "red" to "crimson", "blue" to "cyan", "green" to "acid", "orange" to "amber", "purple" to "violet",
        "neo" to "red neo", "snow" to "ice", "frost" to "ice", "flame" to "fire", "ocean" to "water", "wind" to "air",
        "glass" to "glass orb", "orb" to "glass orb", "holo" to "hologram", "outline" to "wireframe",
    )
    private val fillers = setOf("the", "theme", "layout", "style", "flag", "mode", "please", "to", "a", "an", "icons", "icon", "look", "skin")

    internal fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9+ ]"), " ").split(' ').filter { it.isNotBlank() && it !in fillers }.joinToString(" ")

    /**
     * Fuzzy match of [query] against [options]: alias → exact → prefix → contains → token → edit distance. The
     * distance allowed grows with the query (none for up to 3 letters, 1 under 7, else 2) and the first letter
     * must match, so "ice" never becomes "Fire" and "pay" never "Maps".
     */
    fun resolve(query: String, options: List<Pair<Int, String>>, useAliases: Boolean = true): Int? {
        val raw = norm(query)
        if (raw.isEmpty()) return null
        val q = (if (useAliases) aliases[raw]?.let(::norm) else null) ?: raw
        val opts = options.map { it.first to norm(it.second) }
        opts.firstOrNull { it.second == q }?.let { return it.first }
        opts.firstOrNull { it.second.startsWith(q) || q.startsWith(it.second) && it.second.length >= 3 }?.let { return it.first }
        opts.firstOrNull { it.second.split(' ').any { w -> w == q } }?.let { return it.first }
        opts.firstOrNull { it.second.contains(q) }?.let { return it.first }
        val best = opts.filter { it.second.firstOrNull() == q.first() }.minByOrNull { lev(it.second, q) } ?: return null
        return if (lev(best.second, q) <= maxDistance(q)) best.first else null
    }

    /** Edit distance a query of this length may be from an option. */
    internal fun maxDistance(q: String): Int = when {
        q.length <= 3 -> 0
        q.length < 7 -> 1
        else -> 2
    }

    private fun lev(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }

    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)

    /** Tool specs shared by the Muse and the agent. Names are prefixed-free and stable. */
    val specs: List<ToolSpec> = listOf(
        LauncherTools.tool("arc_switch_layout", "Change ARC's home layout. Main: Arc + Rail, Simple. Experimental: Bubble Cloud, Terminal, Orbit, Retro Deck.", "name" to str("Layout name as the user said it")),
        LauncherTools.tool("arc_switch_theme", "Change ARC's theme, including elements (Fire, Ice…), occasions (New Year), country flags (UAE…) and the user's custom themes.", "name" to str("Theme name as the user said it")),
        LauncherTools.tool("arc_set_icon_style", "Change ARC's icon style (Original, Neon, Hologram, Mono, Wireframe, Glass orb).", "name" to str("Icon style name")),
        LauncherTools.tool("arc_toggle", "Turn an ARC setting on or off: glass, ambient (motion), haptics, labels, compact.", "name" to str("glass | ambient | haptics | labels | compact"), "on" to bool("true = on, false = off")),
        LauncherTools.tool("arc_open_panel", "Open an ARC panel: style, widgets, signals (notifications), settings, search, focus, gestures, ai.", "panel" to str("Panel name")),
        LauncherTools.tool("arc_scroll_to", "Scroll the Arc home screen to an app or a letter.", "target" to str("App name or a single letter")),
        LauncherTools.tool("arc_pin_app", "Pin or unpin an app in ARC's favourites.", "name" to str("App name"), "pin" to bool("true = pin, false = unpin")),
        LauncherTools.tool("arc_hide_app", "Hide an app from ARC's home and search.", "name" to str("App name")),
        LauncherTools.tool("arc_add_widget", "Add an ARC widget: now playing, event, system, world clock, note.", "kind" to str("Widget kind")),
        LauncherTools.tool("arc_focus_mode", "Turn ARC's Focus mode on or off.", "on" to bool("true = on")),
        LauncherTools.tool("arc_focus_timer", "Start a focus (deep work) timer.", "minutes" to int("Minutes, 5-120")),
        LauncherTools.tool("arc_home_apps", "List the apps currently on ARC's home screen and the active layout."),
    )

    fun handles(name: String) = specs.any { it.name == name }

    fun execute(call: ToolCall): ToolResult {
        val s = sink ?: return ToolResult(call.id, call.name, "ARC isn't running right now.", isError = true)
        val a = call.args
        fun ok(m: String) = ToolResult(call.id, call.name, m)
        fun err(m: String) = ToolResult(call.id, call.name, m, isError = true)
        return when (call.name) {
            "arc_switch_layout" -> resolve(a.optString("name"), s.layouts())?.let { s.setLayout(it); ok("Layout is now ${s.layouts().first { p -> p.first == it }.second}.") }
                ?: err("Unknown layout. Options: ${s.layouts().distinctBy { it.first }.joinToString { it.second }}")
            "arc_switch_theme" -> resolve(a.optString("name"), s.themes())?.let { s.setTheme(it); ok("Theme is now ${s.themes().first { p -> p.first == it }.second}.") }
                ?: err("Unknown theme. Options: ${s.themes().joinToString { it.second }}")
            "arc_set_icon_style" -> resolve(a.optString("name"), s.iconStyles())?.let { s.setIconStyle(it); ok("Icon style changed.") }
                ?: err("Unknown icon style. Options: ${s.iconStyles().joinToString { it.second }}")
            "arc_toggle" -> s.toggle(a.optString("name").lowercase().trim(), if (a.has("on")) a.optBoolean("on") else null)
                ?.let { ok("${a.optString("name")} is now ${if (it) "on" else "off"}.") } ?: err("Unknown setting. Options: ${toggles.joinToString()}")
            "arc_open_panel" -> if (s.openPanel(a.optString("panel").lowercase().trim())) ok("Opened.") else err("Unknown panel. Options: ${panels.joinToString()}")
            "arc_scroll_to" -> s.scrollArcTo(a.optString("target"))?.let { ok("Showing $it.") } ?: err("Nothing on the Arc matches that.")
            "arc_pin_app" -> s.pin(a.optString("name"), a.optBoolean("pin", true))?.let { ok("${if (a.optBoolean("pin", true)) "Pinned" else "Unpinned"} $it.") } ?: err("No app matches that name.")
            "arc_hide_app" -> s.hide(a.optString("name"))?.let { ok("Hid $it.") } ?: err("No app matches that name.")
            "arc_add_widget" -> if (s.addWidget(a.optString("kind"))) ok("Widget added.") else err("Unknown widget. Options: ${widgetKinds.keys.joinToString()}")
            "arc_focus_mode" -> { s.focusMode(a.optBoolean("on", true)); ok("Focus mode ${if (a.optBoolean("on", true)) "on" else "off"}.") }
            "arc_focus_timer" -> ok("Focus timer started for ${s.startFocusTimer(a.optInt("minutes", 25).coerceIn(5, 120))} minutes.")
            "arc_home_apps" -> ok("Layout: ${s.currentLayout()}. Home apps: ${s.homeScreenApps().take(30).joinToString()}")
            else -> err("Unknown tool ${call.name}.")
        }
    }
}
