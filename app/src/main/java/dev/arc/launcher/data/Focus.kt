package dev.arc.launcher.data

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Calendar

/** Pure rules, kept apart from storage so they can be unit-tested. */
object FocusRules {
    /**
     * Whether [minuteOfDay] on [dayOfWeek] (Calendar.SUNDAY..SATURDAY) falls in the schedule.
     * Overnight windows (start > end, e.g. 22:00–07:00) wrap past midnight.
     */
    fun inSchedule(minuteOfDay: Int, dayOfWeek: Int, startMin: Int, endMin: Int, weekdaysOnly: Boolean): Boolean {
        if (weekdaysOnly && (dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY)) return false
        return if (startMin <= endMin) minuteOfDay in startMin until endMin
        else minuteOfDay >= startMin || minuteOfDay < endMin
    }

    fun isActive(enabled: Boolean, scheduleOn: Boolean, inSchedule: Boolean) = enabled || (scheduleOn && inSchedule)

    fun shouldGate(active: Boolean, distracting: Boolean) = active && distracting

    /** A session counts until ARC is back in front, capped so a forgotten app doesn't count all night. */
    fun sessionMs(startedAt: Long, endedAt: Long, capMs: Long = 3 * 60 * 60 * 1000L): Long =
        (endedAt - startedAt).coerceIn(0, capMs)

    /** "1h12m", "45m", "0m". */
    fun format(ms: Long): String {
        val m = ms / 60_000
        return if (m >= 60) "${m / 60}h${"%02d".format(m % 60)}m" else "${m}m"
    }
}

/**
 * Focus mode: the user marks apps as distracting; while Focus is on (manually or by schedule),
 * launching one goes through a short breathing gate first. Time spent in distracting apps is
 * estimated from ARC's own launches (no permission), or read from UsageStats when the user grants it.
 */
object Focus {
    private lateinit var sp: SharedPreferences

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled

    private val _scheduleOn = MutableStateFlow(false)
    val scheduleOn: StateFlow<Boolean> = _scheduleOn

    private val _distracting = MutableStateFlow<Set<String>>(emptySet())
    val distracting: StateFlow<Set<String>> = _distracting

    /** Distracting-app time today (ms). */
    private val _todayMs = MutableStateFlow(0L)
    val todayMs: StateFlow<Long> = _todayMs

    var startMin = 9 * 60; private set
    var endMin = 17 * 60; private set
    var weekdaysOnly = true; private set

    private var openKey: String? = null
    private var openPkg: String? = null
    private var openedAt = 0L

    fun init(context: Context) {
        if (::sp.isInitialized) return
        sp = context.applicationContext.getSharedPreferences("arc_focus", Context.MODE_PRIVATE)
        _enabled.value = sp.getBoolean("enabled", false)
        _scheduleOn.value = sp.getBoolean("schedule_on", false)
        startMin = sp.getInt("start_min", 9 * 60)
        endMin = sp.getInt("end_min", 17 * 60)
        weekdaysOnly = sp.getBoolean("weekdays_only", true)
        _distracting.value = sp.getStringSet("distracting", emptySet()).orEmpty().toSet()
        _todayMs.value = if (sp.getString("day", null) == today()) sp.getLong("today_ms", 0L) else 0L
    }

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        sp.edit { putBoolean("enabled", on) }
    }

    fun setSchedule(on: Boolean, start: Int = startMin, end: Int = endMin, weekdays: Boolean = weekdaysOnly) {
        _scheduleOn.value = on
        startMin = start; endMin = end; weekdaysOnly = weekdays
        sp.edit { putBoolean("schedule_on", on); putInt("start_min", start); putInt("end_min", end); putBoolean("weekdays_only", weekdays) }
    }

    fun isDistracting(key: String) = key in _distracting.value

    fun toggleDistracting(key: String) {
        val set = _distracting.value.let { if (key in it) it - key else it + key }
        _distracting.value = set
        sp.edit { putStringSet("distracting", set) }
    }

    fun isActive(now: Calendar = Calendar.getInstance()): Boolean = FocusRules.isActive(
        _enabled.value,
        _scheduleOn.value,
        FocusRules.inSchedule(now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE), now.get(Calendar.DAY_OF_WEEK), startMin, endMin, weekdaysOnly),
    )

    fun shouldGate(key: String, now: Calendar = Calendar.getInstance()) = FocusRules.shouldGate(isActive(now), isDistracting(key))

    fun scheduleLabel(): String =
        "%02d:%02d–%02d:%02d%s".format(startMin / 60, startMin % 60, endMin / 60, endMin % 60, if (weekdaysOnly) " weekdays" else " daily")

    /** Called from vm.launch: remembers which distracting app is in front and since when. */
    fun onLaunch(key: String, pkg: String, now: Long = System.currentTimeMillis()) {
        if (!isDistracting(key)) { openKey = null; return }
        openKey = key; openPkg = pkg; openedAt = now
    }

    /** Called when ARC is back in front: closes the session (or re-reads UsageStats when allowed). */
    fun onHomeResume(context: Context, now: Long = System.currentTimeMillis()) {
        rollDay()
        if (hasUsageAccess(context)) {
            usageStatsToday(context)?.let { setToday(it) }
        } else if (openKey != null) {
            setToday(_todayMs.value + FocusRules.sessionMs(openedAt, now))
        }
        openKey = null
    }

    private fun setToday(ms: Long) {
        _todayMs.value = ms
        sp.edit { putString("day", today()); putLong("today_ms", ms) }
    }

    private fun rollDay() {
        if (sp.getString("day", null) != today()) setToday(0L)
    }

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Accurate foreground time today for distracting packages; null if unavailable. */
    private fun usageStatsToday(context: Context): Long? = runCatching {
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val pkgs = _distracting.value.map { it.substringBefore('/') }.toSet()
        usm.queryAndAggregateUsageStats(start, System.currentTimeMillis())
            .filterKeys { it in pkgs }
            .values.sumOf { it.totalTimeInForeground }
    }.getOrNull()

    private fun today(): String = Calendar.getInstance().let { "${it.get(Calendar.YEAR)}-${it.get(Calendar.DAY_OF_YEAR)}" }
}
