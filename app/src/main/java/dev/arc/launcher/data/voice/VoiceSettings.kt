package dev.arc.launcher.data.voice

import dev.arc.launcher.data.ai.DEFAULT_WAKE_PHRASE
import dev.arc.launcher.data.ai.MUSE_NAME
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** When the Muse listens for its wake phrase. OFF is the default: nothing touches the mic until the user opts in. */
enum class VoiceMode(val title: String, val subtitle: String) {
    OFF("Off", "$MUSE_NAME only listens when you hold the dial or orb"),
    HOLD("Hold to talk", "Same as Off, plus spoken follow-ups and voice confirmations"),
    WAKE_ON_SCREEN("Wake word on home", "\"Hey $MUSE_NAME\" works while ARC is on screen"),
    WAKE_ALWAYS("Wake word always", "\"Hey $MUSE_NAME\" works whenever the phone is unlocked"),
    WAKE_CHARGING("Wake word while charging", "\"Hey $MUSE_NAME\" works only while the phone charges"),
    ;

    val usesWakeWord get() = this == WAKE_ON_SCREEN || this == WAKE_ALWAYS || this == WAKE_CHARGING
}

/** Where Andy's spoken answers come from. */
enum class VoiceSource(val title: String) {
    /** Kokoro on a cloud speech API, paid with the user's own key. */
    CLOUD("Cloud (premium)"),
    /** The phone's own speech engine (or the bundled offline Kokoro): free, and the default. */
    PHONE("Phone (free)"),
}

/** Hands-free voice preferences, in their own prefs file so they never mix with launcher prefs. */
class VoiceSettings private constructor(context: Context) {
    private val sp = context.getSharedPreferences("arc_voice", Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(
        runCatching { VoiceMode.valueOf(sp.getString("mode", VoiceMode.OFF.name)!!) }.getOrDefault(VoiceMode.OFF)
    )
    val mode: StateFlow<VoiceMode> = _mode

    private val _phrase = MutableStateFlow(sp.getString("phrase", DEFAULT_PHRASE) ?: DEFAULT_PHRASE)
    val phrase: StateFlow<String> = _phrase

    private val _continuous = MutableStateFlow(sp.getBoolean("continuous", true))
    val continuous: StateFlow<Boolean> = _continuous

    private val _bargeIn = MutableStateFlow(sp.getBoolean("barge_in", true))
    val bargeIn: StateFlow<Boolean> = _bargeIn

    private val _lowBatteryPause = MutableStateFlow(sp.getBoolean("low_battery_pause", true))
    val lowBatteryPause: StateFlow<Boolean> = _lowBatteryPause

    private val _naturalVoice = MutableStateFlow(sp.getBoolean("natural_voice", true))
    /** Speak with the bundled offline Kokoro voice instead of the phone's TextToSpeech. */
    val naturalVoice: StateFlow<Boolean> = _naturalVoice

    // v1.0 renumbered the voices, so ids saved for the old model live under the old key and are ignored.
    private val _speaker = MutableStateFlow(sp.getInt("speaker_v1", KokoroVoice.DEFAULT_SPEAKER))
    /** Kokoro speaker id, an index into [KokoroVoice.SPEAKERS]. */
    val speaker: StateFlow<Int> = _speaker

    private val _systemVoiceName = MutableStateFlow(sp.getString("system_voice", null))
    /** The phone-engine voice the user picked (a TextToSpeech voice name), or null for Andy's default choice. */
    val systemVoiceName: StateFlow<String?> = _systemVoiceName

    private val _preferNetworkVoice = MutableStateFlow(sp.getBoolean("prefer_network_voice", true))
    /** Use Google's online neural voices while the phone is online; they sound far better than the on-device ones. */
    val preferNetworkVoice: StateFlow<Boolean> = _preferNetworkVoice

    // Phone until the user picks Cloud: a fresh install has no key that pays for it.
    private val _source = MutableStateFlow(
        runCatching { VoiceSource.valueOf(sp.getString("source", VoiceSource.PHONE.name)!!) }.getOrDefault(VoiceSource.PHONE)
    )
    val source: StateFlow<VoiceSource> = _source

    private val _cloudBaseUrl = MutableStateFlow(sp.getString("cloud_base_url", null) ?: CloudVoice.OPENCODE_ZEN)
    /** OpenAI-compatible API root; speech is POSTed to {this}/audio/speech. */
    val cloudBaseUrl: StateFlow<String> = _cloudBaseUrl

    private val _cloudModel = MutableStateFlow(sp.getString("cloud_model", null) ?: CloudVoice.DEFAULT_MODEL)
    val cloudModel: StateFlow<String> = _cloudModel

    private val _cloudVoice = MutableStateFlow(sp.getString("cloud_voice", null) ?: CloudVoice.DEFAULT_VOICE)
    /** The cloud voice the user picked; [CloudVoices.pick] swaps in one that speaks the chosen language. */
    val cloudVoice: StateFlow<String> = _cloudVoice

    private val _cloudUseAiKey = MutableStateFlow(sp.getBoolean("cloud_use_ai_key", true))
    /** Pay for the cloud voice with the AI provider's OpenCode key (when the provider is OpenCode). */
    val cloudUseAiKey: StateFlow<Boolean> = _cloudUseAiKey

    private val _locale = MutableStateFlow(sp.getString("locale", null))
    /**
     * The language (and optionally accent) Andy listens and speaks in, as a BCP-47 tag ("es", "en-GB"), or null for
     * the phone's language. The wake word stays English either way (its offline model is English only).
     */
    val locale: StateFlow<String?> = _locale

    /** [locale] as a [java.util.Locale], the phone's own when none is chosen. */
    fun effectiveLocale(): java.util.Locale = _locale.value?.let(java.util.Locale::forLanguageTag) ?: java.util.Locale.getDefault()

    /**
     * How long Kokoro takes to generate speech compared with how long it plays (measured once per install; -1 =
     * not yet). Above 1 it can't keep up on this phone, so Andy never loads it here and uses the system voice.
     */
    var kokoroSpeed: Float
        get() = sp.getFloat("kokoro_speed", -1f)
        set(v) = sp.edit { putFloat("kokoro_speed", v) }

    fun setSource(v: VoiceSource) { _source.value = v; sp.edit { putString("source", v.name) } }
    fun setCloudBaseUrl(v: String) = v.trim().ifEmpty { CloudVoice.OPENCODE_ZEN }.let { u -> _cloudBaseUrl.value = u; sp.edit { putString("cloud_base_url", u) } }
    fun setCloudModel(v: String) = v.trim().ifEmpty { CloudVoice.DEFAULT_MODEL }.let { m -> _cloudModel.value = m; sp.edit { putString("cloud_model", m) } }
    fun setCloudVoice(v: String) { _cloudVoice.value = v; sp.edit { putString("cloud_voice", v) } }
    fun setCloudUseAiKey(v: Boolean) { _cloudUseAiKey.value = v; sp.edit { putBoolean("cloud_use_ai_key", v) } }
    /** A new language also forgets the picked phone voice: it belonged to the old language. */
    fun setLocale(tag: String?) {
        val clean = tag?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != _locale.value) setSystemVoiceName(null)
        _locale.value = clean
        sp.edit { putString("locale", clean) }
    }

    fun setMode(m: VoiceMode) { _mode.value = m; sp.edit { putString("mode", m.name) } }
    fun setNaturalVoice(v: Boolean) { _naturalVoice.value = v; sp.edit { putBoolean("natural_voice", v) } }
    fun setSystemVoiceName(name: String?) { _systemVoiceName.value = name; sp.edit { putString("system_voice", name) } }
    fun setPreferNetworkVoice(v: Boolean) { _preferNetworkVoice.value = v; sp.edit { putBoolean("prefer_network_voice", v) } }
    fun setSpeaker(id: Int) { _speaker.value = id; sp.edit { putInt("speaker_v1", id) } }

    private val _speechRate = MutableStateFlow(sp.getFloat("speech_rate", 1.0f).coerceIn(MIN_RATE, MAX_RATE))
    /** How fast Andy talks (1 = natural pace), for the phone voice and the natural offline voice. */
    val speechRate: StateFlow<Float> = _speechRate
    fun setSpeechRate(v: Float) = v.coerceIn(MIN_RATE, MAX_RATE).let { r -> _speechRate.value = r; sp.edit { putFloat("speech_rate", r) } }
    fun setPhrase(p: String) {
        val clean = normalizePhrase(p).ifBlank { DEFAULT_PHRASE }
        _phrase.value = clean
        sp.edit { putString("phrase", clean) }
    }
    fun setContinuous(v: Boolean) { _continuous.value = v; sp.edit { putBoolean("continuous", v) } }

    /**
     * Let `adb shell am broadcast -a dev.arc.launcher.SAY …` hand Andy sentences on a release build (debug builds
     * always accept them). Off by default: a cable plus USB debugging must not be enough to drive the phone by voice.
     */
    var allowAdbTestCommands: Boolean
        get() = sp.getBoolean(ADB_TEST_COMMANDS_KEY, false)
        set(v) = sp.edit { putBoolean(ADB_TEST_COMMANDS_KEY, v) }
    fun setBargeIn(v: Boolean) { _bargeIn.value = v; sp.edit { putBoolean("barge_in", v) } }
    fun setLowBatteryPause(v: Boolean) { _lowBatteryPause.value = v; sp.edit { putBoolean("low_battery_pause", v) } }

    companion object {
        const val MIN_RATE = 0.75f
        const val MAX_RATE = 1.4f

        /** [SecureStore] slot of the cloud voice's own key (used when the AI key isn't an OpenCode one). */
        const val CLOUD_KEY_SLOT = "cloud_voice"

        /** Key of [allowAdbTestCommands] in the "arc_voice" prefs (a settings switch can bind to it). */
        const val ADB_TEST_COMMANDS_KEY = "allow_adb_test_commands"

        /** [allowAdbTestCommands] without an instance in hand (settings code, tests). */
        fun setAllowAdbTestCommands(context: Context, allowed: Boolean) { get(context).allowAdbTestCommands = allowed }

        val DEFAULT_PHRASE = DEFAULT_WAKE_PHRASE

        /** Lower-case letters and single spaces: the recogniser's grammar only accepts dictionary words. */
        fun normalizePhrase(p: String) = p.lowercase().replace(Regex("[^a-z' ]"), " ").trim().replace(Regex("\\s+"), " ")

        /** A new instance reading the saved prefs again (tests: proves settings survive a restart). */
        internal fun reload(context: Context) = VoiceSettings(context.applicationContext)

        @Volatile private var instance: VoiceSettings? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: VoiceSettings(context.applicationContext).also { instance = it }
        }
    }
}
