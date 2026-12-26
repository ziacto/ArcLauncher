package dev.arc.launcher.data

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class FeedItem(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val postTime: Long,
    val contentIntent: PendingIntent?,
    val autoCancel: Boolean,
)

/** Process-wide notification state, fed by [ArcNotificationService] once the user grants access. */
object NotificationHub {
    private val _counts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val counts: StateFlow<Map<String, Int>> = _counts

    private val _feed = MutableStateFlow<List<FeedItem>>(emptyList())
    val feed: StateFlow<List<FeedItem>> = _feed

    @Volatile
    internal var service: ArcNotificationService? = null

    internal fun publish(active: Array<StatusBarNotification>, ownPackage: String) {
        val relevant = active.filter { sbn ->
            sbn.isClearable && !sbn.isOngoing && sbn.packageName != ownPackage &&
                sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
        }
        // Keyed per user, so a work-profile app and its personal twin get separate badges.
        val counts = relevant.groupingBy { badgeKey(it.packageName, it.user) }.eachCount()
        if (counts != _counts.value) _counts.value = counts
        _feed.value = relevant.sortedByDescending { it.postTime }.take(20).map { sbn ->
            val extras = sbn.notification.extras
            FeedItem(
                key = sbn.key,
                packageName = sbn.packageName,
                title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                text = (extras.getCharSequence(Notification.EXTRA_TEXT) ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
                    ?.toString().orEmpty(),
                postTime = sbn.postTime,
                contentIntent = sbn.notification.contentIntent,
                autoCancel = sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0,
            )
        }
    }

    internal fun clear() {
        _counts.value = emptyMap()
        _feed.value = emptyList()
    }

    fun dismiss(key: String) {
        runCatching { service?.cancelNotification(key) }
    }

    /** Opens the notification's target, falling back to the app itself. */
    fun open(ctx: Context, item: FeedItem) {
        val opened = item.contentIntent?.let { pi ->
            runCatching {
                if (Build.VERSION.SDK_INT >= 34) {
                    val opts = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    pi.send(ctx, 0, null, null, null, null, opts.toBundle())
                } else {
                    pi.send()
                }
            }.isSuccess
        } ?: false
        if (!opened) {
            ctx.packageManager.getLaunchIntentForPackage(item.packageName)?.let {
                runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
        if (item.autoCancel) dismiss(item.key)
    }

    fun badgeKey(packageName: String, user: android.os.UserHandle) = "$packageName|${user.hashCode()}"

    fun isAccessGranted(ctx: Context) = ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx)

    /** Re-binds the listener if access is granted but the system dropped it (process death, OEM killers). */
    fun ensureBound(ctx: Context) {
        if (service != null || !isAccessGranted(ctx)) return
        runCatching {
            NotificationListenerService.requestRebind(ComponentName(ctx, ArcNotificationService::class.java))
        }
    }

    fun accessIntent(): Intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

class ArcNotificationService : NotificationListenerService() {
    override fun onListenerConnected() {
        NotificationHub.service = this
        dev.arc.launcher.data.guard.PrivacyLog.install(this)
        refresh()
    }

    override fun onListenerDisconnected() {
        if (NotificationHub.service === this) NotificationHub.service = null
        NotificationHub.clear()
        // Aggressive OEM task killers (HiOS, MIUI, ColorOS) unbind listeners; ask to be rebound.
        requestRebind(ComponentName(this, ArcNotificationService::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.isOngoing || !sbn.isClearable) return
        // Scam guard (opt-in, off by default): reads this one notification on-device; returns at once.
        dev.arc.launcher.data.guard.ScamGuard.onPosted(this, sbn)
        refresh()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) = refresh()

    private fun refresh() {
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        NotificationHub.publish(active, packageName)
    }
}
