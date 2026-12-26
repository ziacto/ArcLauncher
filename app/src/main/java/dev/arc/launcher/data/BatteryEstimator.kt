package dev.arc.launcher.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Battery level plus a time estimate. Android only publishes "time until full"
 * (API 28+), so "time until empty" is learned from how fast the level has been
 * dropping: level samples while discharging, a rate over the recent window, level / rate.
 */
data class BatteryState(
    val level: Int = -1,
    val charging: Boolean = false,
    /** Minutes until empty while discharging; null until there's enough data. */
    val minutesLeft: Long? = null,
    /** Minutes until full while charging; null when the system can't tell. */
    val minutesToFull: Long? = null,
)

object BatteryEstimator {
    private const val WINDOW_MS = 3 * 60 * 60 * 1000L // rate over the last 3h of discharge
    private const val MIN_SPAN_MS = 15 * 60 * 1000L // need ≥15 min of data
    private const val MIN_DROP = 2 // and at least a 2% drop
    private const val MAX_SAMPLES = 64

    private val _state = MutableStateFlow(BatteryState())
    val state: StateFlow<BatteryState> = _state

    private var started = false
    /** (timeMillis, level) while discharging, oldest first. */
    private val samples = ArrayDeque<Pair<Long, Int>>()

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val sp = app.getSharedPreferences("battery_est", Context.MODE_PRIVATE)
        sp.getString("samples", null)?.split(';')?.forEach { entry ->
            val (t, l) = entry.split(',').takeIf { it.size == 2 } ?: return@forEach
            val time = t.toLongOrNull() ?: return@forEach
            val level = l.toIntOrNull() ?: return@forEach
            samples.addLast(time to level)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) = onBattery(ctx, intent, sp)
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun onBattery(ctx: Context, intent: Intent, sp: android.content.SharedPreferences) {
        val raw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val level = if (raw < 0) -1 else raw * 100 / scale
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val now = System.currentTimeMillis()

        if (charging) {
            // A charge invalidates the discharge history.
            if (samples.isNotEmpty()) {
                samples.clear()
                sp.edit { remove("samples") }
            }
        } else if (level >= 0 && samples.lastOrNull()?.second != level) {
            // A rise without "charging" (or a reboot gap) also means old samples no longer describe this discharge.
            if ((samples.lastOrNull()?.second ?: -1) < level) samples.clear()
            samples.addLast(now to level)
            while (samples.size > MAX_SAMPLES || (samples.isNotEmpty() && now - samples.first().first > WINDOW_MS)) {
                samples.removeFirst()
            }
            sp.edit { putString("samples", samples.joinToString(";") { "${it.first},${it.second}" }) }
        }

        // ACTION_BATTERY_CHANGED fires every few seconds on a charger (voltage/temperature). Round the
        // estimates to what the header shows and publish only real changes, so idle home stays at 0 frames.
        val next = BatteryState(
            level = level,
            charging = charging,
            minutesLeft = if (charging) null else estimateMinutesLeft(level, now)?.let(::roundForDisplay),
            minutesToFull = if (charging && level < 100) chargeMinutes(ctx)?.let(::roundForDisplay) else null,
        )
        if (next != _state.value) _state.value = next
    }

    private fun estimateMinutesLeft(level: Int, now: Long): Long? {
        val first = samples.firstOrNull() ?: return null
        val span = now - first.first
        val drop = first.second - level
        if (span < MIN_SPAN_MS || drop < MIN_DROP) return null
        val msPerPercent = span.toDouble() / drop
        return (level * msPerPercent / 60_000).toLong().coerceIn(1, 7 * 24 * 60)
    }

    private fun chargeMinutes(ctx: Context): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val ms = ctx.getSystemService(BatteryManager::class.java)?.computeChargeTimeRemaining() ?: -1
        return if (ms > 0) (ms / 60_000).coerceAtLeast(1) else null
    }

    /** 5-minute steps under 2h, 10-minute steps above: precise enough, and stable between broadcasts. */
    private fun roundForDisplay(minutes: Long): Long {
        val step = if (minutes >= 120) 10 else 5
        return ((minutes + step / 2) / step * step).coerceAtLeast(1)
    }

    /** "9H 40M", "45M". */
    fun format(minutes: Long): String = if (minutes >= 60) "${minutes / 60}H ${minutes % 60}M" else "${minutes}M"
}
