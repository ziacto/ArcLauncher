package dev.arc.launcher.unit

import dev.arc.launcher.data.voice.BootReceiver.Companion.decide
import dev.arc.launcher.data.voice.BootStart
import org.junit.Assert.assertEquals
import org.junit.Test

class BootStartTest {
    private fun d(wake: Boolean = true, mic: Boolean = true, model: Boolean = true, a11y: Boolean = false, sdk: Int = 35, viaA11y: Boolean = true) =
        decide(wake, mic, model, a11y, sdk, viaA11y)

    @Test
    fun skipsWhenHandsFreeCouldNotListen() {
        assertEquals(BootStart.SKIP, d(wake = false))
        assertEquals(BootStart.SKIP, d(mic = false))
        assertEquals(BootStart.SKIP, d(model = false))
        assertEquals(BootStart.SKIP, d(wake = false, a11y = true, sdk = 26))
    }

    @Test
    fun accessibilityServiceStartsItWithoutATap() {
        for (sdk in listOf(26, 30, 34, 35, 36)) assertEquals(BootStart.VIA_ACCESSIBILITY, d(a11y = true, sdk = sdk))
    }

    @Test
    fun playBuildNeverStartsTheMicFromTheAccessibilityService() {
        assertEquals(false, dev.arc.launcher.BuildFlags.VOICE_START_VIA_ACCESSIBILITY)
        for (sdk in listOf(30, 34, 35, 36)) assertEquals(BootStart.ASK_TAP, decide(true, true, true, true, sdk))
        assertEquals(BootStart.START_NOW, decide(true, true, true, true, 29))
    }

    @Test
    fun directStartOnlyBeforeWhileInUseRestrictions() {
        assertEquals(BootStart.START_NOW, d(sdk = 26))
        assertEquals(BootStart.START_NOW, d(sdk = 29))
        assertEquals(BootStart.ASK_TAP, d(sdk = 30))
        assertEquals(BootStart.ASK_TAP, d(sdk = 34))
        assertEquals(BootStart.ASK_TAP, d(sdk = 36))
    }
}
