package dev.arc.launcher.data.ai

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import androidx.core.content.edit
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.AppSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/** One launch, with the context it happened in. */
data class LaunchEvent(val key: String, val at: Long, val charging: Boolean, val headphones: Boolean)

/** The phone's situation right now. */
data class DeviceMoment(val at: Long, val charging: Boolean, val headphones: Boolean)

/**
 * On-device next-app prediction: no network, no model download. Each past launch votes for its app,
 * weighted by recency, similarity of time of day and day of week, and matching charging/headphone state.
 */
class Predictor(context: Context) {
    private val app = context.applicationContext
    private val sp = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    /** The event log, parsed from prefs once and kept in memory; every record appends here and writes through. */
    @Volatile private var events: List<LaunchEvent>? = null

    /** Call on every launch (any thread). Keeps the newest [MAX_EVENTS]. */
    @Synchronized
    fun record(key: String) {
        val m = now()
        val all = (load() + LaunchEvent(key, m.at, m.charging, m.headphones)).takeLast(MAX_EVENTS)
        events = all
        sp.edit { putString("events", all.joinToString("\n") { "${it.key}\t${it.at}\t${it.charging}\t${it.headphones}" }) }
    }

    /** Top [n] app keys for right now. */
    suspend fun predict(n: Int): List<String> = withContext(Dispatchers.Default) { rank(load(), now()).take(n) }

    internal fun load(): List<LaunchEvent> = events ?: synchronized(this) {
        events ?: sp.getString("events", "").orEmpty().split('\n').mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 4) null else LaunchEvent(p[0], p[1].toLongOrNull() ?: return@mapNotNull null, p[2] == "true", p[3] == "true")
        }.also { events = it }
    }

    private fun now(): DeviceMoment {
        val bm = app.getSystemService(BatteryManager::class.java)
        val am = app.getSystemService(AudioManager::class.java)
        val phones = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any {
            it.type in setOf(
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET,
            )
        } ?: false
        return DeviceMoment(System.currentTimeMillis(), bm?.isCharging == true, phones)
    }

    companion object {
        const val FILE = "arc_predict"
        const val MAX_EVENTS = 500
        private const val HALF_LIFE_DAYS = 14.0

        /** Pure scoring, exposed for tests. Returns app keys, best first. */
        fun rank(events: List<LaunchEvent>, moment: DeviceMoment): List<String> {
            val cal = Calendar.getInstance()
            cal.timeInMillis = moment.at
            val nowMinute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            val nowDow = cal.get(Calendar.DAY_OF_WEEK)
            val scores = HashMap<String, Double>()
            for (e in events) {
                cal.timeInMillis = e.at
                val minute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
                val dow = cal.get(Calendar.DAY_OF_WEEK)
                val ageDays = (moment.at - e.at).coerceAtLeast(0) / 86_400_000.0
                val recency = exp(-ageDays * kotlin.math.ln(2.0) / HALF_LIFE_DAYS)
                val gap = abs(minute - nowMinute).let { min(it, 1440 - it) } // circular distance in minutes
                val timeOfDay = when {
                    gap <= 90 -> 1.0
                    gap <= 180 -> 0.5
                    else -> 0.2
                }
                val day = when {
                    dow == nowDow -> 1.0
                    isWeekend(dow) == isWeekend(nowDow) -> 0.6
                    else -> 0.3
                }
                val charging = if (e.charging == moment.charging) 1.2 else 1.0
                val phones = if (moment.headphones && e.headphones) 1.6 else 1.0
                scores.merge(e.key, recency * timeOfDay * day * charging * phones, Double::plus)
            }
            return scores.entries.sortedByDescending { it.value }.map { it.key }
        }

        private fun isWeekend(dow: Int) = dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
    }
}

/**
 * Finds apps by what they're for, not only by name: "bank", "photo editor", "music", "chat".
 * A small built-in category map matched against app labels and package names; used as an extra,
 * lower-ranked tier after normal name matching.
 */
object SemanticSearch {
    private val categories: Map<String, List<String>> = mapOf(
        "finance" to listOf("bank", "pay", "wallet", "money", "finance", "card", "invest", "trade", "crypto", "upi", "botim"),
        "photo" to listOf("photo", "gallery", "camera", "snap", "lightroom", "picsart", "editor", "lens", "pic"),
        "music" to listOf("music", "spotify", "audio", "song", "radio", "fm", "podcast", "sound", "deezer", "anghami"),
        "video" to listOf("video", "youtube", "netflix", "tv", "stream", "player", "movie", "prime", "shahid"),
        "maps" to listOf("map", "waze", "navigation", "gps", "earth", "transit", "uber", "careem", "taxi", "ride"),
        "chat" to listOf("chat", "message", "whatsapp", "telegram", "signal", "messenger", "sms", "imo", "slack", "teams"),
        "mail" to listOf("mail", "gmail", "outlook", "inbox"),
        "shopping" to listOf("shop", "amazon", "noon", "store", "mart", "cart", "ebay", "aliexpress", "talabat", "deliveroo"),
        "social" to listOf("instagram", "facebook", "twitter", "x.com", "tiktok", "snapchat", "linkedin", "threads", "reddit"),
        "notes" to listOf("note", "keep", "notion", "docs", "memo", "evernote", "obsidian"),
        "health" to listOf("health", "fit", "step", "workout", "sleep", "heart", "run"),
        "settings" to listOf("settings", "setting", "config"),
        "vpn" to listOf("vpn", "proxy", "secure"),
        "calendar" to listOf("calendar", "schedule", "agenda"),
        "clock" to listOf("clock", "alarm", "timer"),
        "files" to listOf("file", "drive", "storage", "dropbox", "documents"),
    )

    private val synonyms: Map<String, String> = mapOf(
        "banking" to "finance", "bank" to "finance", "payment" to "finance", "pay" to "finance", "money" to "finance",
        "photos" to "photo", "pictures" to "photo", "photo editor" to "photo", "edit photo" to "photo", "camera" to "photo",
        "songs" to "music", "listen" to "music", "podcasts" to "music",
        "watch" to "video", "movies" to "video", "tv" to "video",
        "directions" to "maps", "navigate" to "maps", "ride" to "maps", "taxi" to "maps",
        "messages" to "chat", "texting" to "chat", "messaging" to "chat",
        "email" to "mail", "e-mail" to "mail",
        "buy" to "shopping", "shop" to "shopping", "food" to "shopping",
        "fitness" to "health", "exercise" to "health", "steps" to "health",
        "alarm" to "clock", "timer" to "clock",
        "documents" to "files", "storage" to "files",
    )

    /** Category keywords implied by [query]; empty if the query names no known purpose. */
    fun expand(query: String): Set<String> {
        val q = AppSearch.normalize(query).trim()
        if (q.length < 3) return emptySet()
        val cats = buildSet {
            synonyms[q]?.let { add(it) }
            if (q in categories) add(q)
            synonyms.forEach { (k, v) -> if (q.contains(k)) add(v) }
            categories.forEach { (k, _) -> if (q.contains(k)) add(k) }
        }
        return cats.flatMap { categories.getValue(it) }.toSet()
    }

    /** Apps matching the query's purpose, excluding the ones plain name search already found. */
    fun rank(apps: List<AppInfo>, query: String): List<AppInfo> {
        val words = expand(query)
        if (words.isEmpty()) return emptyList()
        val byName = AppSearch.lexical(apps, query).toSet()
        return apps.filter { a ->
            a !in byName && words.any { w -> a.searchLabel.contains(w) || a.component.packageName.lowercase().contains(w) }
        }
    }

    /** Name matches first, then purpose matches: a drop-in for search lists. */
    fun rankWithSemantic(apps: List<AppInfo>, query: String): List<AppInfo> = AppSearch.rank(apps, query)
}
