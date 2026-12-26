package dev.arc.launcher.data.voice

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Test hook: hands Andy a sentence exactly as if it had been spoken, so voice flows can be demoed and tested
 * from a computer: `adb shell am broadcast -a dev.arc.launcher.SAY -p <package> --es text "mouse on"`, where
 * <package> is `dev.arc.launcher` for release builds and `dev.arc.launcher.debug` for debug builds.
 * The manifest protects it with android.permission.DUMP, which only adb (shell) and the system hold, so no
 * other app can drive the phone through it. It also does nothing while the phone is locked, so a cable
 * plugged into a locked phone with USB debugging on can't make Andy act for whoever holds it.
 */
class VoiceTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = intent.getStringExtra("text")?.trim().orEmpty()
        if (text.isEmpty()) return
        // Debug builds always take test sentences; a release build only once the owner switched the setting on
        // ([VoiceSettings.allowAdbTestCommands]), so a cable and USB debugging alone can't drive the phone.
        if (!accepts(context)) {
            Log.w("VoiceTestReceiver", "ignored: turn on \"allow adb test commands\" in voice settings (release build)")
            return
        }
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        if (keyguard == null || keyguard.isKeyguardLocked) {
            Log.w("VoiceTestReceiver", "ignored: unlock the phone first")
            return
        }
        Handler(Looper.getMainLooper()).post { dev.arc.launcher.data.ai.MuseHost.get(context).onTranscript(text) }
    }

    companion object {
        /** Whether this build and the user's settings let adb hand Andy sentences. */
        fun accepts(context: Context): Boolean {
            val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            return debuggable || VoiceSettings.get(context).allowAdbTestCommands
        }
    }
}
