package dev.arc.launcher.data.guard

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicIntegerArray

/** Something sensitive Andy did, counted (never described) for the privacy dashboard. */
enum class PrivacyEvent(internal val key: String, val label: String) {
    SCREEN_READ("sr", "Screen reads by the agent"),
    SCREENSHOT("ss", "Screenshots sent to your AI"),
    LOCATION("loc", "Location uses"),
    MIC("mic", "Microphone sessions"),
    SCAN("scan", "Notifications scanned"),
    SCAM("scam", "Scam warnings"),
}

/**
 * Per-day counts of [PrivacyEvent]s in their own small prefs file ([FILE], excluded from backup). Only numbers are
 * kept: no text, no app names, no positions. Days older than [KEEP_DAYS] are dropped on the next write, and each
 * day's count is capped at [CAP].
 */
class PrivacyCounters(
    private val sp: SharedPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
    private fun key(d: LocalDate) = "d:$d"

    @Synchronized
    fun record(event: PrivacyEvent, n: Int = 1) {
        if (n <= 0) return
        val d = today()
        val k = key(d)
        val day = runCatching { JSONObject(sp.getString(k, null) ?: "{}") }.getOrDefault(JSONObject())
        day.put(event.key, (day.optLong(event.key) + n).coerceAtMost(CAP))
        val cutoff = key(d.minusDays(KEEP_DAYS.toLong()))
        sp.edit {
            putString(k, day.toString())
            sp.all.keys.filter { it.startsWith("d:") && it < cutoff }.forEach { remove(it) }
        }
    }

    /** Totals over the last [days] days, today included. */
    fun totals(days: Int): Map<PrivacyEvent, Long> {
        val out = EnumMap<PrivacyEvent, Long>(PrivacyEvent::class.java)
        PrivacyEvent.entries.forEach { out[it] = 0L }
        val d = today()
        val from = key(d.minusDays((days - 1).coerceAtLeast(0).toLong()))
        val to = key(d)
        sp.all.forEach { (k, v) ->
            if (!k.startsWith("d:") || k < from || k > to) return@forEach
            val day = runCatching { JSONObject(v as? String ?: return@forEach) }.getOrNull() ?: return@forEach
            PrivacyEvent.entries.forEach { e -> out[e] = out.getValue(e) + day.optLong(e.key) }
        }
        return out
    }

    fun total(event: PrivacyEvent, days: Int): Long = totals(days).getValue(event)

    fun clear() = sp.edit { sp.all.keys.filter { it.startsWith("d:") }.forEach { remove(it) } }

    companion object {
        const val FILE = "arc_privacy"
        const val KEEP_DAYS = 35
        const val CAP = 100_000L
    }
}

/**
 * The app-wide privacy counter. Call sites are one line and cheap ([recordScreenRead] from the agent, [recordMic]
 * where listening starts …). Before a [Context] has installed the store (an agent step in a fresh process), counts
 * wait in memory and are written on [install].
 */
object PrivacyLog {
    @Volatile private var counters: PrivacyCounters? = null
    private val pending = AtomicIntegerArray(PrivacyEvent.entries.size)

    private val _version = MutableStateFlow(0)
    /** Bumped on every change, so an open dashboard redraws. */
    val version: StateFlow<Int> = _version

    fun install(context: Context): PrivacyCounters = counters ?: synchronized(this) {
        counters ?: PrivacyCounters(context.applicationContext.getSharedPreferences(PrivacyCounters.FILE, Context.MODE_PRIVATE)).also { c ->
            counters = c
            PrivacyEvent.entries.forEach { e -> pending.getAndSet(e.ordinal, 0).takeIf { it > 0 }?.let { c.record(e, it) } }
        }
    }

    /** Tests: use [c] (or nothing) as the store. */
    internal fun installForTest(c: PrivacyCounters?) {
        counters = c
        for (i in 0 until pending.length()) pending.set(i, 0)
    }

    fun record(event: PrivacyEvent, context: Context? = null) {
        val c = counters ?: context?.let(::install)
        if (c == null) {
            if (pending.get(event.ordinal) < PrivacyCounters.CAP) pending.incrementAndGet(event.ordinal)
        } else {
            runCatching { c.record(event) }
        }
        _version.value++
    }

    /** The agent read the screen's element list for the AI (one per step / question). */
    fun recordScreenRead() = record(PrivacyEvent.SCREEN_READ)

    /** A screenshot was attached to an AI request. */
    fun recordScreenshot() = record(PrivacyEvent.SCREENSHOT)

    fun recordLocation(context: Context? = null) = record(PrivacyEvent.LOCATION, context)

    /** A listening session started (hold-to-talk, conversation turn or the hands-free microphone). */
    fun recordMic(context: Context? = null) = record(PrivacyEvent.MIC, context)

    fun recordScan(context: Context? = null) = record(PrivacyEvent.SCAN, context)

    fun recordScam(context: Context? = null) = record(PrivacyEvent.SCAM, context)

    fun totals(context: Context, days: Int): Map<PrivacyEvent, Long> = install(context).totals(days)

    fun clear(context: Context) {
        install(context).clear()
        _version.value++
    }
}
