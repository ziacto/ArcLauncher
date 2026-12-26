package dev.arc.launcher.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.Occasion
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit

/** When each occasion theme is offered. The UK has no single national day, so it's never offered. */
object OccasionCalendar {

    /** A window of [days] starting at [start] each year, offering the theme at [themeIndex]. */
    data class Window(
        val id: String,
        val themeIndex: Int,
        val start: MonthDay,
        val days: Int,
        val emoji: String,
        val title: String,
    ) {
        /** The start of the window that contains [date], or null when [date] is outside it. */
        fun seasonStart(date: LocalDate): LocalDate? {
            for (year in listOf(date.year, date.year - 1)) {
                val s = start.atYear(year)
                val offset = ChronoUnit.DAYS.between(s, date)
                if (offset in 0 until days) return s
            }
            return null
        }

        /** Message for the banner on [date]. */
        fun prompt(date: LocalDate): String =
            if (id == "newyear" && date.monthValue == 1) "$emoji Happy New Year! Switch theme?" else "$emoji $title. Switch theme?"
    }

    private data class Day(val code: String, val month: Int, val day: Int, val title: String)

    private val nationalDays = listOf(
        Day("AE", 12, 2, "It's UAE National Day"),
        Day("SA", 9, 23, "It's Saudi National Day"),
        Day("PK", 8, 14, "It's Pakistan Independence Day"),
        Day("IN", 8, 15, "It's India's Independence Day"),
        Day("EG", 7, 23, "It's Egypt's National Day"),
        Day("JO", 5, 25, "It's Jordan's Independence Day"),
        Day("PH", 6, 12, "It's Philippine Independence Day"),
        Day("US", 7, 4, "It's Independence Day"),
        Day("TR", 10, 29, "It's Türkiye's Republic Day"),
        Day("DE", 10, 3, "It's German Unity Day"),
        Day("FR", 7, 14, "It's Bastille Day"),
    )

    val windows: List<Window> by lazy {
        buildList {
            val ny = Accents.indexOfFirst { it.occasion == Occasion.NewYear }
            if (ny >= 0) add(Window("newyear", ny, MonthDay.of(12, 31), 2, "🎆", "It's New Year's Eve"))
            for (d in nationalDays) {
                val idx = Accents.indexOfFirst { (it.occasion as? Occasion.Flag)?.code == d.code }
                if (idx >= 0) add(Window(d.code.lowercase(), idx, MonthDay.of(d.month, d.day), 1, flagEmoji(d.code), d.title))
            }
        }
    }

    fun activeOn(date: LocalDate): Window? = windows.firstOrNull { it.seasonStart(date) != null }

    /** "★ Dec 2" style hint for a theme's picker swatch; null for themes without a date. */
    fun hint(themeIndex: Int): String? {
        val w = windows.firstOrNull { it.themeIndex == themeIndex } ?: return null
        val month = java.time.Month.of(w.start.monthValue).getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())
        return "★ $month ${w.start.dayOfMonth}"
    }

    /** Regional-indicator emoji for an ISO country code, e.g. "AE" → 🇦🇪. */
    fun flagEmoji(code: String): String = code.uppercase().map { Character.toChars(0x1F1E6 + (it - 'A')) }
        .joinToString("") { String(it) }
}

/**
 * Ask-first seasonal switching. Checked only when home becomes visible (no background work):
 *  - on an occasion the user hasn't answered this season → [Action.Ask];
 *  - after an accepted occasion ends → [Action.Restore] the theme they had before, unless they
 *    changed theme themselves in the meantime.
 */
class OccasionSwitcher(private val sp: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("arc_occasions", Context.MODE_PRIVATE))

    sealed interface Action {
        data class Ask(val window: OccasionCalendar.Window, val season: LocalDate) : Action
        data class Restore(val themeIndex: Int) : Action
        data object None : Action
    }

    fun check(date: LocalDate, currentTheme: Int): Action {
        val activeId = sp.getString(KEY_ACTIVE, null)
        val today = OccasionCalendar.activeOn(date)
        if (activeId != null) {
            val season = sp.getString(KEY_SEASON, null)
            val stillOn = today != null && today.id == activeId && today.seasonStart(date).toString() == season
            if (stillOn) return Action.None
            val activeTheme = OccasionCalendar.windows.firstOrNull { it.id == activeId }?.themeIndex
            val previous = sp.getInt(KEY_PREVIOUS, 0)
            sp.edit { remove(KEY_ACTIVE); remove(KEY_SEASON); remove(KEY_PREVIOUS) }
            return if (currentTheme == activeTheme) Action.Restore(previous) else Action.None
        }
        if (today == null || currentTheme == today.themeIndex) return Action.None
        val season = today.seasonStart(date) ?: return Action.None
        return if (sp.contains(answeredKey(today, season))) Action.None else Action.Ask(today, season)
    }

    /** YES: remember the current theme and return the occasion theme to switch to. */
    fun accept(ask: Action.Ask, currentTheme: Int): Int {
        sp.edit {
            putString(answeredKey(ask.window, ask.season), "yes")
            putString(KEY_ACTIVE, ask.window.id)
            putString(KEY_SEASON, ask.season.toString())
            putInt(KEY_PREVIOUS, currentTheme)
        }
        return ask.window.themeIndex
    }

    /** NOT NOW: don't ask again until next year. */
    fun decline(ask: Action.Ask) = sp.edit { putString(answeredKey(ask.window, ask.season), "no") }

    /** The New Year celebration shows once per year. Returns true the first time it's asked for [year]. */
    fun claimCelebration(year: Int): Boolean {
        val key = "celebrated_$year"
        if (sp.getBoolean(key, false)) return false
        sp.edit { putBoolean(key, true) }
        return true
    }

    private fun answeredKey(w: OccasionCalendar.Window, season: LocalDate) = "answered_${w.id}_${season.year}"

    private companion object {
        const val KEY_ACTIVE = "active_id"
        const val KEY_SEASON = "active_season"
        const val KEY_PREVIOUS = "previous_theme"
    }
}

/** "7 DAYS · 2027" before Dec 31; on Dec 31 "HH:MM:SS" (or "HH:MM" when seconds aren't ticking). */
object NewYearCountdown {
    fun text(now: java.time.LocalDateTime, withSeconds: Boolean): String {
        val next = now.year + 1
        val target = LocalDate.of(next, 1, 1).atStartOfDay()
        if (now.monthValue == 12 && now.dayOfMonth == 31) {
            val secs = ChronoUnit.SECONDS.between(now, target).coerceAtLeast(0)
            val h = secs / 3600
            val m = (secs % 3600) / 60
            val s = secs % 60
            return if (withSeconds) "%02d:%02d:%02d · %d".format(h, m, s, next) else "%02d:%02d · %d".format(h, m, next)
        }
        val days = ChronoUnit.DAYS.between(now.toLocalDate(), target.toLocalDate())
        return if (days == 1L) "1 DAY · $next" else "$days DAYS · $next"
    }
}
