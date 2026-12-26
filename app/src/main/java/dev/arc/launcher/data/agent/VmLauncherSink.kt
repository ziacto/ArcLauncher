package dev.arc.launcher.data.agent

import android.content.Intent
import dev.arc.launcher.ArcMode
import dev.arc.launcher.MainActivity
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.AppSearch
import dev.arc.launcher.data.CustomThemes
import dev.arc.launcher.data.Focus
import dev.arc.launcher.data.Wellbeing
import dev.arc.launcher.ui.IconStyle
import dev.arc.launcher.ui.overlay.LayoutOptions
import dev.arc.launcher.ui.theme.Accents

/** [LauncherCommandSink] backed by the live ViewModel, so commands work on every layout. */
class VmLauncherSink(private val vm: MainViewModel) : LauncherCommandSink {
    private val app get() = vm.getApplication<android.app.Application>()

    /** Panels and the Arc are only visible with ARC in front, so bring it there first. */
    private fun bringToFront() {
        runCatching {
            app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    private fun find(name: String): AppInfo? = AppSearch.rank(vm.visibleApps.value, name).firstOrNull()

    // Current names first (replies use the first match per id), then old ones such as "Dot Matrix" so they still resolve.
    override fun layouts() = LayoutOptions.map { it.id to it.name } + LayoutOptions.flatMap { o -> o.aliases.map { o.id to it } }
    override fun setLayout(id: Int) = vm.prefs.setLayout(id)
    override fun currentLayout() = LayoutOptions.firstOrNull { it.id == vm.prefs.layout.value }?.name ?: "ARC + RAIL"

    override fun themes(): List<Pair<Int, String>> =
        Accents.mapIndexed { i, t -> i to t.name } + CustomThemes.themes.value.map { it.id to it.name }
    override fun setTheme(index: Int) = vm.prefs.setAccent(index)

    override fun iconStyles() = IconStyle.names.mapIndexed { i, n -> i to n }
    override fun setIconStyle(id: Int) = vm.prefs.setIconStyle(id)

    override fun toggle(name: String, on: Boolean?): Boolean? {
        val pref = when (name) {
            "glass", "liquid glass" -> vm.prefs.glass
            "ambient", "motion", "animations" -> vm.prefs.ambient
            "haptics", "vibration" -> vm.prefs.haptics
            "labels", "names", "app labels" -> vm.prefs.showLabels
            "compact", "density" -> vm.prefs.compact
            else -> return null
        }
        val v = on ?: !pref.value
        pref.set(v)
        return v
    }

    override fun openPanel(panel: String): Boolean {
        val target = when (panel) {
            "style", "theme", "themes" -> Overlay.Style
            "widgets", "widget" -> Overlay.Widgets
            "signals", "notifications" -> Overlay.Notifications
            // Focus and gesture setup live in Settings.
            "settings", "focus", "gestures" -> Overlay.Settings
            "search", "apps", "drawer" -> Overlay.Search
            "ai", "muse", "ai settings" -> Overlay.Ai
            else -> return false
        }
        bringToFront()
        vm.overlay.value = target
        return true
    }

    override fun scrollArcTo(query: String): String? {
        val q = query.trim()
        val letter = q.singleOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' || it == '#' }
        val target = letter ?: find(q)?.letter ?: return null
        bringToFront()
        vm.overlay.value = Overlay.None
        vm.setMode(ArcMode.Letter(target))
        return if (letter != null) "the $letter apps" else find(q)?.label
    }

    override fun pin(appName: String, pin: Boolean): String? {
        val a = find(appName) ?: return null
        val pinned = a.key in vm.prefs.favorites.value
        if (pinned != pin) vm.prefs.toggleFavorite(a.key)
        return a.label
    }

    override fun hide(appName: String): String? {
        val a = find(appName) ?: return null
        vm.prefs.setHidden(a.key, true)
        return a.label
    }

    override fun addWidget(kind: String): Boolean {
        val k = kind.lowercase().trim()
        val id = LauncherCommands.widgetKinds.entries.firstOrNull { k.contains(it.key) || it.key.contains(k) }?.value ?: return false
        vm.prefs.addWidget(id)
        return true
    }

    override fun focusMode(on: Boolean) = Focus.setEnabled(on)

    override fun startFocusTimer(minutes: Int): Int {
        // ARC's focus timer runs fixed-length sessions; start (or restart) one.
        Wellbeing.resetFocus()
        Wellbeing.startFocus()
        return Wellbeing.focus.value.sessionMin
    }

    override fun homeScreenApps() = vm.arcApps.value.map { it.label }
}
