package dev.arc.launcher.data.guard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.arc.launcher.LockService
import dev.arc.launcher.data.NotificationHub
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.data.ai.MuseHost
import dev.arc.launcher.data.ai.Tally
import dev.arc.launcher.data.ai.UsageFeature
import dev.arc.launcher.data.ai.UsageMeter
import dev.arc.launcher.data.voice.VoskModelStore
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** AI requests over a period: totals and the per-feature split (from [UsageMeter]'s per-day counts). */
data class AiUse(
    val calls: Long = 0,
    val usd: Double = 0.0,
    val includedCalls: Long = 0,
    val unpricedCalls: Long = 0,
    val byFeature: List<Pair<String, Tally>> = emptyList(),
    val freeMode: Boolean = false,
)

/** One permission the app declares, whether it's granted now, and what it's for. */
data class PermissionState(val id: String, val name: String, val purpose: String, val granted: Boolean)

/** One kind of data Andy keeps on this phone. [bytes] is null for things measured in items, not size. */
data class StoredData(val kind: Kind, val label: String, val detail: String, val bytes: Long? = null, val clearable: Boolean = true) {
    enum class Kind { CACHE, VOICE_MODEL, CHAT, MEMORY, USAGE, PRIVACY }
}

/** Everything the privacy dashboard shows for one period. */
data class PrivacySnapshot(
    val days: Int,
    val ai: AiUse,
    val counts: Map<PrivacyEvent, Long>,
    val permissions: List<PermissionState>,
    val stored: List<StoredData>,
    val scamGuardOn: Boolean,
)

/** Builds the dashboard's numbers (all from this phone) and performs its Clear / Delete actions. */
object PrivacyReport {
    /** Sums [UsageMeter]'s day records ("d:YYYY-MM-DD") for the last [days] days, today included. */
    fun aiUse(sp: SharedPreferences, days: Int, clock: () -> Long = System::currentTimeMillis, zone: ZoneId = ZoneId.systemDefault()): AiUse {
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        val from = "d:${today.minusDays((days - 1).coerceAtLeast(0).toLong())}"
        val to = "d:$today"
        val per = LinkedHashMap<UsageFeature, Tally>()
        sp.all.forEach { (k, v) ->
            if (!k.startsWith("d:") || k < from || k > to) return@forEach
            val f = runCatching { JSONObject(v as? String ?: return@forEach).optJSONObject("f") }.getOrNull() ?: return@forEach
            f.keys().forEach { name ->
                val feature = runCatching { UsageFeature.valueOf(name) }.getOrNull() ?: return@forEach
                per[feature] = (per[feature] ?: Tally()) + Tally.fromJson(f.optJSONObject(name))
            }
        }
        val total = per.values.fold(Tally()) { a, b -> a + b }
        return AiUse(
            calls = total.calls, usd = total.usd, includedCalls = total.includedCalls, unpricedCalls = total.unpricedCalls,
            byFeature = per.entries.sortedByDescending { it.value.calls }.map { it.key.label to it.value },
        )
    }

    fun permissions(context: Context): List<PermissionState> {
        fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        return buildList {
            add(PermissionState("notif_access", "Notification access", "Unread badges, your notification feed and Scam guard", NotificationHub.isAccessGranted(context)))
            if (LockService.supported) add(PermissionState("accessibility", "Accessibility", "Double-tap to lock, screen help and phone tasks you ask for", runCatching { LockService.isEnabled(context) }.getOrDefault(false)))
            add(PermissionState("mic", "Microphone", "Talking to $MUSE_NAME and the hands-free wake word", has(Manifest.permission.RECORD_AUDIO)))
            add(PermissionState("location", "Location", "Nearby help, news, weather (approximate); emergency share (precise)", has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)))
            add(PermissionState("calendar", "Calendar", "Your next event on home and reminders $MUSE_NAME adds", has(Manifest.permission.READ_CALENDAR) || has(Manifest.permission.WRITE_CALENDAR)))
            add(PermissionState("contacts", "Contacts", "Your contacts on the arc, read on this phone only; never sent to the AI", has(Manifest.permission.READ_CONTACTS)))
            add(PermissionState("phone", "Phone", "Only if you turn on Call directly (AI & Andy); otherwise the dialer opens", has(Manifest.permission.CALL_PHONE)))
            add(PermissionState("post", "Notifications", "Scam warnings and the hands-free voice notice", NotificationManagerCompat.from(context).areNotificationsEnabled()))
            if (Build.VERSION.SDK_INT >= 29) add(PermissionState("activity", "Physical activity", "The step counter on the Retro layout", has(Manifest.permission.ACTIVITY_RECOGNITION)))
        }
    }

    /** The system page where [id] can be turned off (or on). */
    fun permissionIntent(context: Context, id: String): Intent {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        val i = when (id) {
            "notif_access" -> NotificationHub.accessIntent()
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "post" -> if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName) else details
            else -> details
        }
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun voiceModelDir(context: Context) = File(context.filesDir, "vosk-small-en-us")

    /** Data on this phone. Walks the cache folder: call off the main thread. */
    fun stored(context: Context): List<StoredData> {
        val facts = runCatching { AiSettings.get(context).memory.value.size }.getOrDefault(0)
        val usage = runCatching { UsageMeter.get(context).month().total.calls }.getOrDefault(0)
        val alerts = ScamGuard.store(context).alerts.value.size
        val voice = sizeOf(voiceModelDir(context))
        return listOfNotNull(
            StoredData(StoredData.Kind.CACHE, "Cache", "Learn articles, catalogues, prices and shared images", sizeOf(context.cacheDir)),
            if (voice > 0) StoredData(StoredData.Kind.VOICE_MODEL, "Offline wake-word pack", "Downloaded speech model for “Hey $MUSE_NAME”", voice) else null,
            StoredData(StoredData.Kind.CHAT, "Chat with $MUSE_NAME", "Kept in memory while $MUSE_NAME runs, never saved to storage"),
            StoredData(StoredData.Kind.MEMORY, "$MUSE_NAME's memory", if (facts == 1) "1 fact you asked $MUSE_NAME to remember" else "$facts facts you asked $MUSE_NAME to remember"),
            StoredData(StoredData.Kind.USAGE, "AI usage counts", "$usage requests this month: counts and cost estimates only"),
            StoredData(StoredData.Kind.PRIVACY, "Privacy counters & scam history", if (alerts == 1) "1 warning, numbers only" else "$alerts warnings, numbers only"),
        )
    }

    /** Clears one kind of stored data. Chat must be cleared on the main thread (the Muse lives there). */
    fun clear(context: Context, kind: StoredData.Kind) {
        when (kind) {
            StoredData.Kind.CACHE -> context.cacheDir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
            StoredData.Kind.VOICE_MODEL -> runCatching { VoskModelStore.get(context).delete() }.onFailure { voiceModelDir(context).deleteRecursively() }
            StoredData.Kind.CHAT -> runCatching { MuseHost.peek()?.reset() }
            StoredData.Kind.MEMORY -> runCatching { AiSettings.get(context).wipeMemory() }
            StoredData.Kind.USAGE -> runCatching { UsageMeter.get(context).reset() }
            StoredData.Kind.PRIVACY -> { PrivacyLog.clear(context); ScamGuard.clearHistory(context) }
        }
    }

    /**
     * "Delete all Andy data": every kind above. The launcher's own layout, the AI connection and its key stay (the
     * system's App info › Clear storage removes those too).
     */
    fun deleteAll(context: Context) = StoredData.Kind.entries.forEach { clear(context, it) }

    fun snapshot(context: Context, days: Int): PrivacySnapshot {
        val meter = runCatching { UsageMeter.get(context) }.getOrNull()
        val ai = aiUse(context.getSharedPreferences(UsageMeter.FILE, Context.MODE_PRIVATE), days).copy(freeMode = meter?.freeModeActive() == true)
        return PrivacySnapshot(
            days = days,
            ai = ai,
            counts = PrivacyLog.totals(context, days),
            permissions = permissions(context),
            stored = stored(context),
            scamGuardOn = ScamGuard.store(context).enabled.value,
        )
    }

    internal fun sizeOf(f: File): Long = if (!f.exists()) 0L else if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun bytes(b: Long): String = when {
        b <= 0 -> "Empty"
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> "${b / 1024} KB"
        b < 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
        else -> String.format(java.util.Locale.US, "%.2f GB", b / 1073741824.0)
    }
}
