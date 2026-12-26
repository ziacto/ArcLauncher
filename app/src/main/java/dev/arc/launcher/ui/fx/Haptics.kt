package dev.arc.launcher.ui.fx

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.compositionLocalOf

/**
 * Semantic haptics. Every call site says what happened (tick, select, confirm…) and this picks the
 * crispest feedback the device offers: composition primitives on API 31+ when the actuator supports
 * them, the newer semantic constants on API 30/34+, and the classic constants below that.
 * Callers pass the user's haptics preference; the system "touch feedback" setting is honoured too.
 */
/** The user's haptics preference, provided once by ArcApp for composables that don't hold the VM. */
val LocalHapticsEnabled = compositionLocalOf { true }

object Haptics {
    /** A detent: focus passing the lens, a dial wedge entered. */
    fun tick(view: View, enabled: Boolean = true) {
        if (!enabled) return
        if (primitive(view, VibrationEffect.Composition.PRIMITIVE_TICK, .35f)) return
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** One letter on the A–Z rail: lighter than [tick], since it fires rapidly while scrubbing. */
    fun railTick(view: View, enabled: Boolean = true) {
        if (!enabled) return
        if (Build.VERSION.SDK_INT >= 34) {
            view.performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
            return
        }
        if (primitive(view, VibrationEffect.Composition.PRIMITIVE_TICK, .25f)) return
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** A tap that chooses something (dial wedge, core, chip). */
    fun select(view: View, enabled: Boolean = true) {
        if (!enabled) return
        if (primitive(view, VibrationEffect.Composition.PRIMITIVE_CLICK, .5f)) return
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    fun confirm(view: View, enabled: Boolean = true) {
        if (!enabled) return
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
    }

    fun reject(view: View, enabled: Boolean = true) {
        if (!enabled) return
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
    }

    fun longPress(view: View, enabled: Boolean = true) {
        if (!enabled) return
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    /** A drag-style gesture begins (draw pad, hold-to-talk). */
    fun gestureStart(view: View, enabled: Boolean = true) {
        if (!enabled) return
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.LONG_PRESS)
    }

    fun gestureEnd(view: View, enabled: Boolean = true) {
        if (!enabled) return
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /** Plays a single composition primitive; false when unsupported so the caller falls back. */
    private fun primitive(view: View, id: Int, scale: Float): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        val ctx = view.context
        if (!systemHapticsOn(ctx)) return true // the user turned touch feedback off system-wide
        val vibrator = vibrator(ctx) ?: return false
        if (!vibrator.areAllPrimitivesSupported(id)) return false
        return runCatching {
            vibrator.vibrate(VibrationEffect.startComposition().addPrimitive(id, scale).compose())
        }.isSuccess
    }

    private fun systemHapticsOn(ctx: Context) =
        Settings.System.getInt(ctx.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0

    private var cached: Vibrator? = null

    private fun vibrator(ctx: Context): Vibrator? {
        cached?.let { return it }
        val v = if (Build.VERSION.SDK_INT >= 31) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Vibrator::class.java)
        }
        return v?.takeIf { it.hasVibrator() }?.also { cached = it }
    }
}
