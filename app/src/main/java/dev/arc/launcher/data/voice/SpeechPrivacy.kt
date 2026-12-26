package dev.arc.launcher.data.voice

import android.content.Context
import android.os.Build
import android.speech.SpeechRecognizer

/**
 * The honest privacy line for voice. The wake word (Vosk) always runs on this phone; what is said after it goes to
 * the Muse's recogniser, which is on-device only where Android offers on-device recognition (API 31+). Otherwise it
 * is the phone's speech service (often Google's), which may send the audio to its servers.
 */
object SpeechPrivacy {
    fun onDeviceRecognition(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    /** Settings › Battery & privacy. */
    fun settingsLine(onDevice: Boolean): String =
        "The wake word is detected on this phone: no audio is sent while it listens. " + if (onDevice) {
            "What you say after it is turned into text on this phone too, and only that text is sent to the AI you chose."
        } else {
            "What you say after it is turned into text by your phone's speech service (often Google's), which may process " +
                "the audio online. Only the recognised text is sent to the AI you chose."
        }

    /** The listening notification: short, and true on every phone. */
    const val NOTIFICATION_LINE = "Wake word runs on this phone"
}
