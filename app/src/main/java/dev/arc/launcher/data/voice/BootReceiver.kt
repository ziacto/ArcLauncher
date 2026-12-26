package dev.arc.launcher.data.voice

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.arc.launcher.BuildFlags
import dev.arc.launcher.LockService
import dev.arc.launcher.data.ai.MUSE_NAME

/** What to do about hands-free voice when the phone has booted or ARC was updated. */
enum class BootStart {
    /** Wake word off, or it couldn't listen anyway (no mic permission, no model). */
    SKIP,
    /**
     * ARC's accessibility service is on: it starts the service when it connects (see [LockService]). Only when
     * [BuildFlags.VOICE_START_VIA_ACCESSIBILITY] is on; never in the Play build.
     */
    VIA_ACCESSIBILITY,
    /** Before Android 11 a boot-started microphone service may record: start it now. */
    START_NOW,
    /** Android 11+ (and always in the Play build): only a user tap may start the microphone. */
    ASK_TAP,
}

/**
 * Brings "Hey Andy" back after a reboot or an update, without opening ARC.
 *
 * Route: Android 14+ forbids starting a microphone foreground service from BOOT_COMPLETED, and since Android 11
 * a microphone service started from the background records silence (while-in-use restriction). The exemption
 * that needs no tap is an enabled accessibility service: the system binds it with BIND_INCLUDE_CAPABILITIES and
 * BIND_ALLOW_BACKGROUND_ACTIVITY_STARTS, so its process may start a while-in-use FGS and use the mic. So
 * [LockService.onServiceConnected] starts voice (it connects at every boot by itself); this receiver covers the
 * rest: a direct start on old Android, otherwise a quiet "tap to start" notification (a notification tap is
 * also an exemption).
 *
 * The Play build ([BuildFlags.VOICE_START_VIA_ACCESSIBILITY] false) never uses the accessibility route: on Android 11+
 * it always posts the tap-to-start notification.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val decision = decide(
            usesWakeWord = VoiceSettings.get(context).mode.value.usesWakeWord,
            micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            modelReady = VoskModelStore.get(context).isReady,
            accessibilityEnabled = LockService.isEnabled(context),
            sdk = Build.VERSION.SDK_INT,
            viaAccessibilityAllowed = BuildFlags.VOICE_START_VIA_ACCESSIBILITY,
        )
        when (decision) {
            BootStart.SKIP -> Unit
            // Usually already connected by now; if not, onServiceConnected does it.
            BootStart.VIA_ACCESSIBILITY -> if (LockService.isConnected) VoiceService.ensureRunning(context)
            BootStart.START_NOW -> VoiceService.ensureRunning(context)
            BootStart.ASK_TAP -> offerStart(context)
        }
    }

    companion object {
        private const val CHANNEL = "muse_voice_start"

        /** Pure, so the rules are unit-tested. */
        fun decide(
            usesWakeWord: Boolean, micGranted: Boolean, modelReady: Boolean, accessibilityEnabled: Boolean, sdk: Int,
            viaAccessibilityAllowed: Boolean = BuildFlags.VOICE_START_VIA_ACCESSIBILITY,
        ): BootStart = when {
            !usesWakeWord || !micGranted || !modelReady -> BootStart.SKIP
            accessibilityEnabled && viaAccessibilityAllowed -> BootStart.VIA_ACCESSIBILITY
            sdk < Build.VERSION_CODES.R -> BootStart.START_NOW
            else -> BootStart.ASK_TAP
        }

        /** Low-priority notice whose tap starts the service directly (same id, so the service replaces it). */
        fun offerStart(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "$MUSE_NAME voice start", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Offers to turn \"Hey $MUSE_NAME\" back on after the phone restarts"
                    setShowBadge(false)
                })
            }
            val start = PendingIntent.getForegroundService(
                context, 1, Intent(context, VoiceService::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Tap to start hands-free $MUSE_NAME")
                .setContentText("Your phone restarted, so \"Hey $MUSE_NAME\" is paused until you tap")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(start)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(VoiceService.NOTIF_ID, n) } // no-op without POST_NOTIFICATIONS
        }
    }
}
