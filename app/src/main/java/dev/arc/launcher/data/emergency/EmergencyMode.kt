package dev.arc.launcher.data.emergency

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the launcher shows the emergency home, and whether "max battery saving" is on. It survives restarts (a
 * crash or reboot during an emergency lands back on the emergency home).
 *
 * Integration seam for the voice orchestrator: hands-free listening should check [wakeWordAllowed] (false while
 * emergency mode runs with max battery saving) and stop the wake-word microphone until it turns true again.
 */
object EmergencyMode {
    private var sp: android.content.SharedPreferences? = null

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active

    private val _maxSaving = MutableStateFlow(true)
    val maxSaving: StateFlow<Boolean> = _maxSaving

    private val _wakeWordAllowed = MutableStateFlow(true)
    /** False while emergency mode runs with max battery saving: the wake word should stay off. */
    val wakeWordAllowed: StateFlow<Boolean> = _wakeWordAllowed

    /** True while emergency mode runs with max battery saving: ambient animation and effects should stay off. */
    val savingNow: Boolean get() = _active.value && _maxSaving.value

    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences("emergency", Context.MODE_PRIVATE)
        sp = p
        _active.value = p.getBoolean("active", false)
        _maxSaving.value = p.getBoolean("max_saving", true)
        publish()
    }

    fun setActive(on: Boolean) {
        _active.value = on
        sp?.edit { putBoolean("active", on) }
        publish()
    }

    fun setMaxSaving(on: Boolean) {
        _maxSaving.value = on
        sp?.edit { putBoolean("max_saving", on) }
        publish()
    }

    private fun publish() { _wakeWordAllowed.value = !savingNow }
}
