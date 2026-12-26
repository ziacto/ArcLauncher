package dev.arc.launcher.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** A daily habit; [done] is for today and resets at midnight (history is kept for streaks). */
data class Habit(val id: String, val name: String, val done: Boolean)

/** A one-off to-do item (no daily reset). */
data class Todo(val id: String, val text: String, val done: Boolean)

/**
 * Wellbeing data shared by the calm layouts (Retro Deck, Dot Matrix): habits, to-dos, steps
 * and the longest screen-off break today. Everything lives in its own "arc_wellbeing" prefs file.
 */
object Wellbeing {
    const val MAX_HABITS = 6
    private const val HISTORY_DAYS = 60

    private lateinit var sp: SharedPreferences
    private var screenTracking = false

    private val _habits = MutableStateFlow<List<Habit>>(emptyList())
    val habits: StateFlow<List<Habit>> = _habits

    private val _todos = MutableStateFlow<List<Todo>>(emptyList())
    val todos: StateFlow<List<Todo>> = _todos

    /** Steps since local midnight, or null until the step counter has reported. */
    private val _stepsToday = MutableStateFlow<Long?>(null)
    val stepsToday: StateFlow<Long?> = _stepsToday

    /** Longest screen-off stretch today, in ms. Only measured while ARC's process is alive. */
    private val _longestBreakMs = MutableStateFlow(0L)
    val longestBreakMs: StateFlow<Long> = _longestBreakMs

    /** Retro palette index; -1 = automatic. */
    private val _retroPalette = MutableStateFlow(-1)
    val retroPalette: StateFlow<Int> = _retroPalette

    fun init(context: Context) {
        if (::sp.isInitialized) return
        sp = context.applicationContext.getSharedPreferences("arc_wellbeing", Context.MODE_PRIVATE)
        _retroPalette.value = sp.getInt("retro_palette", -1)
        _longestBreakMs.value = if (sp.getString("break_day", null) == today()) sp.getLong("break_max", 0L) else 0L
        if (!sp.contains("habits")) {
            sp.edit { putString("habits", listOf("Walk for 30 minutes", "Text someone you love", "Ten minutes outside").joinToString("\n") { "${newId()}\t$it" }) }
        }
        loadHabits()
        loadTodos()
    }

    // --- Habits ---------------------------------------------------------------------------

    private fun habitDefs(): List<Pair<String, String>> =
        sp.getString("habits", "").orEmpty().split('\n').mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size == 2 && parts[1].isNotBlank()) parts[0] to parts[1] else null
        }

    private fun doneToday(): Set<String> = sp.getStringSet("done_${today()}", emptySet()).orEmpty()

    /** Re-reads today's state; call when the day may have rolled over (e.g. on resume). */
    fun loadHabits() {
        val done = doneToday()
        _habits.value = habitDefs().map { (id, name) -> Habit(id, name, id in done) }
    }

    fun toggleHabit(id: String) {
        val key = "done_${today()}"
        val done = doneToday().toMutableSet().apply { if (!remove(id)) add(id) }
        sp.edit { putStringSet(key, done) }
        pruneHistory()
        loadHabits()
    }

    fun addHabit(name: String) {
        val defs = habitDefs()
        if (name.isBlank() || defs.size >= MAX_HABITS) return
        saveHabitDefs(defs + (newId() to name.trim()))
    }

    fun renameHabit(id: String, name: String) {
        if (name.isBlank()) return
        saveHabitDefs(habitDefs().map { if (it.first == id) id to name.trim() else it })
    }

    fun deleteHabit(id: String) = saveHabitDefs(habitDefs().filterNot { it.first == id })

    private fun saveHabitDefs(defs: List<Pair<String, String>>) {
        sp.edit { putString("habits", defs.joinToString("\n") { "${it.first}\t${it.second}" }) }
        loadHabits()
    }

    /** Consecutive days, ending today or yesterday, on which every current habit was done. */
    fun streakDays(): Int {
        val ids = habitDefs().map { it.first }.toSet()
        if (ids.isEmpty()) return 0
        val fmt = dayFormat()
        var day = System.currentTimeMillis()
        var streak = 0
        // Today only counts once it's complete; an unfinished today doesn't break the streak.
        if (!sp.getStringSet("done_${fmt.format(Date(day))}", emptySet()).orEmpty().containsAll(ids)) day -= DAY_MS
        while (sp.getStringSet("done_${fmt.format(Date(day))}", emptySet()).orEmpty().containsAll(ids)) {
            streak++
            day -= DAY_MS
        }
        return streak
    }

    private fun pruneHistory() {
        val cutoff = dayFormat().format(Date(System.currentTimeMillis() - HISTORY_DAYS * DAY_MS))
        val stale = sp.all.keys.filter { it.startsWith("done_") && it.removePrefix("done_") < cutoff }
        if (stale.isNotEmpty()) sp.edit { stale.forEach { remove(it) } }
    }

    // --- To-dos ---------------------------------------------------------------------------

    private fun loadTodos() {
        _todos.value = sp.getString("todos", "").orEmpty().split('\n').mapNotNull { line ->
            val p = line.split('\t')
            if (p.size == 3 && p[2].isNotBlank()) Todo(p[0], p[2], p[1] == "1") else null
        }
    }

    private fun saveTodos(list: List<Todo>) {
        sp.edit { putString("todos", list.joinToString("\n") { "${it.id}\t${if (it.done) 1 else 0}\t${it.text}" }) }
        _todos.value = list
    }

    fun addTodo(text: String) {
        if (text.isNotBlank()) saveTodos(_todos.value + Todo(newId(), text.trim(), false))
    }

    fun toggleTodo(id: String) = saveTodos(_todos.value.map { if (it.id == id) it.copy(done = !it.done) else it })

    fun deleteTodo(id: String) = saveTodos(_todos.value.filterNot { it.id == id })

    // --- Steps ----------------------------------------------------------------------------

    /**
     * Feed raw TYPE_STEP_COUNTER values (steps since boot). The first reading of a day, or one
     * lower than the stored base (reboot), becomes the new base, so steps before ARC saw the
     * counter that day aren't counted.
     */
    fun onStepCounter(counter: Long) {
        val day = today()
        var base = sp.getLong("steps_base", -1L)
        if (sp.getString("steps_day", null) != day || base < 0 || counter < base) {
            base = counter
            sp.edit { putString("steps_day", day); putLong("steps_base", base) }
        }
        _stepsToday.value = counter - base
    }

    // --- Longest break --------------------------------------------------------------------

    /** Starts screen on/off tracking once per process. */
    fun startScreenTracking(context: Context) {
        if (screenTracking) return
        screenTracking = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val now = System.currentTimeMillis()
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> sp.edit { putLong("screen_off_at", now) }
                    Intent.ACTION_SCREEN_ON -> {
                        val offAt = sp.getLong("screen_off_at", 0L)
                        if (offAt <= 0L) return
                        // A break that started before midnight only counts its part after midnight.
                        val gap = now - maxOf(offAt, startOfToday())
                        val day = today()
                        val prev = if (sp.getString("break_day", null) == day) sp.getLong("break_max", 0L) else 0L
                        if (gap > prev) {
                            sp.edit { putString("break_day", day); putLong("break_max", gap) }
                            _longestBreakMs.value = gap
                        } else if (sp.getString("break_day", null) != day) {
                            _longestBreakMs.value = 0L
                        }
                        sp.edit { remove("screen_off_at") }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(context.applicationContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** Clears a stale value when the day rolls over without a screen-on event. */
    fun refreshDay() {
        if (sp.getString("break_day", null) != today()) _longestBreakMs.value = 0L
        loadHabits()
    }

    // --- Retro palette ---------------------------------------------------------------------

    fun setRetroPalette(index: Int) {
        _retroPalette.value = index
        sp.edit { putInt("retro_palette", index) }
    }

    /** Done/not-done for habit [id] over the last [days] days, oldest first, today last. */
    fun habitHistory(id: String, days: Int = 7): List<Boolean> {
        val fmt = dayFormat()
        val now = System.currentTimeMillis()
        return (days - 1 downTo 0).map { back ->
            id in sp.getStringSet("done_${fmt.format(Date(now - back * DAY_MS))}", emptySet()).orEmpty()
        }
    }

    // --- Focus timer -----------------------------------------------------------------------

    /** Pomodoro-style focus timer. [endsAt] is wall-clock so a running timer survives the app being killed. */
    data class FocusState(
        val sessionMin: Int = 25,
        val breakMin: Int = 5,
        val sessionsToday: Int = 0,
        val running: Boolean = false,
        val endsAt: Long = 0L,
        val remainingMs: Long = 25 * 60_000L,
    )

    private val _focus = MutableStateFlow(FocusState())
    val focus: StateFlow<FocusState> = _focus

    /** Loads the saved timer; called lazily so [init]'s order doesn't matter. */
    private fun loadFocus() {
        val sessions = if (sp.getString("focus_day", null) == today()) sp.getInt("focus_sessions", 0) else 0
        val base = FocusState(sessionsToday = sessions)
        _focus.value = base.copy(
            running = sp.getBoolean("focus_running", false),
            endsAt = sp.getLong("focus_ends", 0L),
            remainingMs = sp.getLong("focus_remaining", base.sessionMin * 60_000L),
        )
    }

    fun focusInit(context: Context) {
        init(context)
        loadFocus()
    }

    private fun saveFocus(f: FocusState) {
        _focus.value = f
        sp.edit {
            putBoolean("focus_running", f.running)
            putLong("focus_ends", f.endsAt)
            putLong("focus_remaining", f.remainingMs)
            putString("focus_day", today())
            putInt("focus_sessions", f.sessionsToday)
        }
    }

    fun startFocus() {
        val f = _focus.value
        if (!f.running) saveFocus(f.copy(running = true, endsAt = System.currentTimeMillis() + f.remainingMs))
    }

    fun pauseFocus() {
        val f = _focus.value
        if (f.running) saveFocus(f.copy(running = false, remainingMs = (f.endsAt - System.currentTimeMillis()).coerceAtLeast(0L)))
    }

    fun resetFocus() {
        val f = _focus.value
        saveFocus(f.copy(running = false, endsAt = 0L, remainingMs = f.sessionMin * 60_000L))
    }

    /** Ends the current session: counts it and rearms a fresh one (paused). */
    fun completeFocus() {
        val f = _focus.value
        saveFocus(f.copy(running = false, endsAt = 0L, remainingMs = f.sessionMin * 60_000L, sessionsToday = f.sessionsToday + 1))
    }

    // --- Helpers --------------------------------------------------------------------------

    private const val DAY_MS = 24L * 60 * 60 * 1000

    private fun dayFormat() = SimpleDateFormat("yyyyMMdd", Locale.US)

    private fun today() = dayFormat().format(Date())

    private fun startOfToday(): Long = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun newId() = UUID.randomUUID().toString().take(8)

    /** "2h 15m", "45m", "0m". */
    fun formatDuration(ms: Long): String {
        val m = ms / 60_000
        return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
    }
}
