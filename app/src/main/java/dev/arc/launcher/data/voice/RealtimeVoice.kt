package dev.arc.launcher.data.voice

/**
 * Low-latency duplex voice (OpenAI Realtime / Gemini Live). NOT IMPLEMENTED YET: hands-free voice
 * currently runs speech-to-text → the user's AI → text-to-speech. This is the seam a realtime
 * implementation plugs into, so the service and conversation flow don't change.
 */
interface RealtimeVoice {
    /** Whether this provider/config supports realtime audio at all. */
    fun supported(): Boolean

    /** Stream 16 kHz mono PCM in; [onAudioOut] receives the model's PCM to play; [onText] its transcript. */
    suspend fun converse(pcmIn: suspend () -> ShortArray?, onAudioOut: (ShortArray) -> Unit, onText: (String) -> Unit)

    fun close()
}
