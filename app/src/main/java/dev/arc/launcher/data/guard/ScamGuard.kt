package dev.arc.launcher.data.guard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import dev.arc.launcher.data.ai.MUSE_NAME
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * One scam warning. Persisted fields hold no message content: the app, the time, the score, the generic reasons and a
 * one-way hash of the sender (for "Mark safe"). The sender's name lives in memory only ([ScamGuard.senderOf]).
 */
data class ScamAlert(
    val id: Long,
    val at: Long,
    val packageName: String,
    val appLabel: String,
    val score: Int,
    val reasons: List<String>,
    val status: Status = Status.NEW,
    val senderHash: String = "",
) {
    enum class Status { NEW, DISMISSED, SAFE }

    internal fun toJson(): JSONObject = JSONObject().put("id", id).put("at", at).put("pkg", packageName).put("app", appLabel)
        .put("score", score).put("why", JSONArray(reasons)).put("st", status.name).put("sh", senderHash)

    companion object {
        internal fun fromJson(o: JSONObject) = ScamAlert(
            id = o.optLong("id"), at = o.optLong("at"), packageName = o.optString("pkg"), appLabel = o.optString("app"),
            score = o.optInt("score"),
            reasons = o.optJSONArray("why")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
            status = runCatching { Status.valueOf(o.optString("st")) }.getOrDefault(Status.NEW),
            senderHash = o.optString("sh"),
        )
    }
}

/** Scam guard's switch, its capped, self-expiring history and the senders the user marked safe (hashes only). */
class ScamGuardStore(private val sp: SharedPreferences, private val clock: () -> Long = System::currentTimeMillis) {
    private val _alerts = MutableStateFlow(load())
    /** Every warning of the last [KEEP_MS], newest first. */
    val alerts: StateFlow<List<ScamAlert>> = _alerts

    private val _enabled = MutableStateFlow(sp.getBoolean(ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled

    fun setEnabled(on: Boolean) {
        sp.edit { putBoolean(ENABLED, on) }
        _enabled.value = on
    }

    private fun load(): List<ScamAlert> {
        val a = runCatching { JSONArray(sp.getString(HISTORY, null) ?: "[]") }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { runCatching { ScamAlert.fromJson(a.getJSONObject(it)) }.getOrNull() }.fresh()
    }

    private fun List<ScamAlert>.fresh(): List<ScamAlert> {
        val cutoff = clock() - KEEP_MS
        return filter { it.at >= cutoff }.sortedByDescending { it.at }.take(MAX_HISTORY)
    }

    @Synchronized
    private fun save(list: List<ScamAlert>) {
        val kept = list.fresh()
        _alerts.value = kept
        sp.edit { putString(HISTORY, JSONArray(kept.map { it.toJson() }).toString()) }
    }

    /** Drops expired entries (also done on every write). */
    fun prune() = save(_alerts.value)

    @Synchronized
    fun add(alert: ScamAlert) = save(listOf(alert) + _alerts.value.filter { it.id != alert.id })

    @Synchronized
    fun setStatus(id: Long, status: ScamAlert.Status) {
        val a = _alerts.value.firstOrNull { it.id == id } ?: return
        if (status == ScamAlert.Status.SAFE && a.senderHash.isNotEmpty()) {
            val safe = safeSenders() + a.senderHash
            sp.edit { putStringSet(SAFE, safe.toList().takeLast(MAX_SAFE).toSet()) }
        }
        save(_alerts.value.map { if (it.id == id) it.copy(status = status) else it })
    }

    fun safeSenders(): Set<String> = sp.getStringSet(SAFE, emptySet()).orEmpty()

    fun isSafe(senderHash: String) = senderHash.isNotEmpty() && senderHash in safeSenders()

    /** Clears the history and the safe-sender list (the switch stays as it is). */
    fun clear() {
        sp.edit { remove(HISTORY); remove(SAFE) }
        _alerts.value = emptyList()
    }

    companion object {
        const val FILE = "arc_guard"
        private const val ENABLED = "enabled"
        private const val HISTORY = "history"
        private const val SAFE = "safe_senders"
        const val MAX_HISTORY = 30
        const val MAX_SAFE = 100
        const val KEEP_MS = 30L * 24 * 60 * 60 * 1000
    }
}

/**
 * Scam & spam guard: opt-in (off by default). While on, each message notification (SMS, chat and e-mail apps) is
 * scored on this phone by [ScamDetector]; a likely scam gets a warning card on home and a gentle notification. Message
 * text is read in memory and dropped right away: nothing is stored or sent anywhere.
 */
object ScamGuard {
    const val CHANNEL = "andy_scam_guard"
    private const val NOTIF_BASE = 7_300
    internal const val ACTION_DISMISS = "dev.arc.launcher.guard.DISMISS"
    internal const val ACTION_SAFE = "dev.arc.launcher.guard.SAFE"
    internal const val EXTRA_ID = "alert_id"

    @Volatile private var store: ScamGuardStore? = null

    fun store(context: Context): ScamGuardStore = store ?: synchronized(this) {
        store ?: ScamGuardStore(context.applicationContext.getSharedPreferences(ScamGuardStore.FILE, Context.MODE_PRIVATE)).also { store = it }
    }

    internal fun installForTest(s: ScamGuardStore?) { store = s }

    /** Senders kept in memory for the card (alert id → notification title). Never written to storage. */
    private val senders = java.util.concurrent.ConcurrentHashMap<Long, String>()

    fun senderOf(id: Long): String? = senders[id]

    private val worker by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "scam-guard").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    }

    /** Recently scanned notifications (key + text hash), so updates of the same message aren't re-scanned. */
    private val seen = object : LinkedHashMap<String, Boolean>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 64
    }

    /** SMS, chat and e-mail apps whose notifications are checked (besides any notification marked message / e-mail). */
    internal val MESSAGING_APPS = setOf(
        "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms", "com.android.messaging",
        "com.transsion.message", "com.sh.smart.mms", "com.miui.mms", "com.oneplus.mms", "com.coloros.mms", "com.huawei.message",
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms", "com.facebook.orca",
        "com.viber.voip", "com.imo.android.imoim", "im.thebot.messenger", "com.truecaller", "com.google.android.gm",
        "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail", "com.samsung.android.email.provider",
        "ch.protonmail.android", "com.google.android.apps.googlevoice", "com.instagram.android",
    )

    internal fun shouldScan(packageName: String, category: String?, ownPackage: String): Boolean {
        if (packageName == ownPackage || packageName.startsWith("dev.arc.launcher")) return false
        return category == Notification.CATEGORY_MESSAGE || category == Notification.CATEGORY_EMAIL ||
            packageName in MESSAGING_APPS || ".mms" in packageName || "messag" in packageName || packageName.endsWith(".email")
    }

    /**
     * The hook from the notification listener: a new notification was posted. Returns at once; the check runs on a
     * background thread. Does nothing while scam guard is off.
     */
    fun onPosted(context: Context, sbn: StatusBarNotification) {
        val s = store(context)
        if (!s.enabled.value) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (!shouldScan(sbn.packageName, n.category, context.packageName)) return
        val extras = n.extras ?: return
        val title = (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: extras.getCharSequence(Notification.EXTRA_TITLE))
            ?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        if (text.isBlank()) return
        val sig = sbn.key + "|" + text.hashCode()
        synchronized(seen) { if (seen.put(sig, true) != null) return }
        val app = context.applicationContext
        val pkg = sbn.packageName
        val at = sbn.postTime
        worker.execute { runCatching { check(app, pkg, title, text, at) } }
    }

    /** Scores one message and, when it looks like a scam, records and announces the warning. Returns the alert. */
    fun check(context: Context, packageName: String, title: String, text: String, at: Long = System.currentTimeMillis()): ScamAlert? {
        PrivacyLog.recordScan(context)
        val verdict = ScamDetector.analyze(text, title)
        if (!verdict.isScam) return null
        val s = store(context)
        val senderHash = hash(packageName + "|" + title.trim().lowercase())
        if (s.isSafe(senderHash)) return null
        val label = runCatching {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() })
        val alert = ScamAlert(at * 10 + (senderHash.hashCode() and 7), at, packageName, label, verdict.score, verdict.reasons, senderHash = senderHash)
        if (title.isNotBlank()) senders[alert.id] = title.take(60)
        s.add(alert)
        PrivacyLog.recordScam(context)
        notify(context, alert)
        return alert
    }

    fun dismiss(context: Context, id: Long) {
        store(context).setStatus(id, ScamAlert.Status.DISMISSED)
        cancel(context, id)
    }

    fun markSafe(context: Context, id: Long) {
        store(context).setStatus(id, ScamAlert.Status.SAFE)
        cancel(context, id)
    }

    fun clearHistory(context: Context) {
        store(context).alerts.value.forEach { cancel(context, it.id) }
        store(context).clear()
        senders.clear()
    }

    private fun notifId(id: Long) = NOTIF_BASE + (id % 500).toInt()

    private fun cancel(context: Context, id: Long) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(notifId(id)) }
    }

    private fun notify(context: Context, alert: ScamAlert) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Scam guard warnings", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "$MUSE_NAME warns you when a message looks like a scam. Checked on this phone only."
                setShowBadge(true)
            })
        }
        fun action(act: String, req: Int) = PendingIntent.getBroadcast(
            context, req, Intent(context, ScamActionReceiver::class.java).setAction(act).putExtra(EXTRA_ID, alert.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, notifId(alert.id), it.putExtra(EXTRA_ID, alert.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val id = notifId(alert.id)
        val body = buildString {
            append("A message in ${alert.appLabel} has scam signs:\n")
            alert.reasons.take(3).forEach { append("• ").append(it).append('\n') }
            append("Never share codes, PINs or card details.")
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("$MUSE_NAME: this message looks like a scam")
            .setContentText("Never share codes · from ${alert.appLabel}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .apply { open?.let { setContentIntent(it) } }
            .addAction(0, "Dismiss", action(ACTION_DISMISS, id * 2))
            .addAction(0, "Mark safe", action(ACTION_SAFE, id * 2 + 1))
            .apply { open?.let { addAction(0, "Learn why", it) } }
            .build()
        runCatching { nm.notify(id, n) } // no-op without POST_NOTIFICATIONS; the card on home still shows
    }

    internal fun hash(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
}

/** The notification's Dismiss / Mark safe buttons. Not exported: only this app's own PendingIntents reach it. */
class ScamActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(ScamGuard.EXTRA_ID, -1L).takeIf { it >= 0 } ?: return
        when (intent.action) {
            ScamGuard.ACTION_DISMISS -> ScamGuard.dismiss(context, id)
            ScamGuard.ACTION_SAFE -> ScamGuard.markSafe(context, id)
        }
    }
}
