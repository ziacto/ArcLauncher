@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.voice

import dev.arc.launcher.data.ai.MUSE_NAME
import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import dev.arc.launcher.ui.theme.Shapes
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.data.voice.FRAME_SAMPLES
import dev.arc.launcher.data.voice.KokoroVoice
import dev.arc.launcher.data.voice.ListenState
import dev.arc.launcher.data.voice.SAMPLE_RATE
import dev.arc.launcher.data.voice.VoiceHooks
import dev.arc.launcher.data.voice.VoiceMode
import dev.arc.launcher.data.voice.VoiceService
import dev.arc.launcher.data.voice.VoiceSettings
import dev.arc.launcher.data.voice.VoiceSource
import dev.arc.launcher.data.voice.CloudVoices
import dev.arc.launcher.data.voice.CloudVoiceKey
import dev.arc.launcher.data.voice.SystemVoice
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.SecureStore
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.arc.launcher.data.voice.VoskModelStore
import dev.arc.launcher.data.voice.VoskWakeWord
import dev.arc.launcher.data.voice.WakePipeline
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.ToggleRow
import dev.arc.launcher.ui.theme.LocalArc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The VOICE part of AI & Andy settings. The simple part ([advanced] false): hands-free mode, wake phrase, the
 * one-time model download (only until it's installed), the voice and the language. The advanced part: follow-ups,
 * barge-in, battery guard, the phone voice list, the cloud voice key and server, the model itself and the
 * live wake-word tester.
 */
@Composable
fun VoiceSection(advanced: Boolean = false) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { VoiceSettings.get(ctx) }
    val models = remember { VoskModelStore.get(ctx) }
    val mode by settings.mode.collectAsStateWithLifecycle()
    val phrase by settings.phrase.collectAsStateWithLifecycle()
    val continuous by settings.continuous.collectAsStateWithLifecycle()
    val bargeIn by settings.bargeIn.collectAsStateWithLifecycle()
    val lowBattery by settings.lowBatteryPause.collectAsStateWithLifecycle()
    val naturalVoice by settings.naturalVoice.collectAsStateWithLifecycle()
    val speaker by settings.speaker.collectAsStateWithLifecycle()
    val systemVoice by settings.systemVoiceName.collectAsStateWithLifecycle()
    val preferNetwork by settings.preferNetworkVoice.collectAsStateWithLifecycle()
    val source by settings.source.collectAsStateWithLifecycle()
    val kokoroTooSlow = remember { KokoroVoice.get(ctx).isTooSlow }
    val modelState by models.state.collectAsStateWithLifecycle()
    val listen by VoiceHooks.listenState.collectAsStateWithLifecycle()

    var micGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askMic = rememberLauncherForActivityResult(remember { ActivityResultContracts.RequestPermission() }) { granted ->
        micGranted = granted
        if (granted) VoiceService.ensureRunning(ctx)
    }
    val askNotif = rememberLauncherForActivityResult(remember { ActivityResultContracts.RequestPermission() }) { }

    fun choose(m: VoiceMode) {
        settings.setMode(m)
        if (m.usesWakeWord) {
            if (!micGranted) askMic.launch(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
            VoiceService.ensureRunning(ctx)
        } else {
            VoiceService.stop(ctx)
        }
    }

    if (!advanced) {
        SectionLabel("HANDS-FREE")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            VoiceMode.entries.forEach { m -> HudChip(m.title.uppercase(), selected = m == mode) { choose(m) } }
        }
        Body(mode.subtitle)
        if (mode.usesWakeWord) {
            HudText(
                "● " + listen.label.uppercase(),
                Modifier.padding(top = 6.dp),
                color = if (listen.listening) c.accent else c.textDim,
                size = 11.sp,
            )
        }

        SectionLabel("WAKE PHRASE")
        var draft by remember(phrase) { mutableStateOf(phrase) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                draft, { draft = it },
                Modifier.weight(1f).border(1.dp, c.textDim.copy(alpha = .5f), Shapes.s).padding(12.dp),
                singleLine = true,
                textStyle = TextStyle(color = c.text, fontSize = 16.sp),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { settings.setPhrase(draft) }),
            )
            HudChip("SAVE", Modifier.padding(start = 8.dp)) { settings.setPhrase(draft); VoiceService.ensureRunning(ctx) }
        }
        Body("Two or three ordinary English words work best, e.g. \"hey andy\".")
        // The wake word can't work without the offline model: offer it here until it's installed.
        if (mode.usesWakeWord && modelState != VoskModelStore.State.Ready) ModelDownload(modelState, models)

        VoiceSourcePicker(settings, advanced = false)
        if (source == VoiceSource.PHONE) {
            ToggleRow("Natural offline voice", "Lifelike speech with no internet (English)", naturalVoice) {
                settings.setNaturalVoice(it)
            }
            if (naturalVoice && kokoroTooSlow) {
                Body("The natural voice is too slow on this phone; using the system voice")
            } else if (naturalVoice) {
                // One chip that opens the list, so 28 names don't crowd the page.
                var showSpeakers by remember { mutableStateOf(false) }
                FlowRow(Modifier.padding(top = 4.dp)) {
                    val chip = Modifier.padding(end = 8.dp, bottom = 8.dp)
                    HudChip("VOICE: ${KokoroVoice.label(speaker).uppercase()} ${if (showSpeakers) "▴" else "▾"}", chip) { showSpeakers = !showSpeakers }
                    if (showSpeakers) KokoroVoice.SPEAKERS.indices.forEach { id ->
                        HudChip(KokoroVoice.label(id), chip, selected = id == speaker) { settings.setSpeaker(id); showSpeakers = false }
                    }
                }
            }
        }
        SpeedPicker(settings)
        LanguagePicker(settings)
        return
    }

    SectionLabel("OFFLINE SPEECH MODEL")
    ModelDownload(modelState, models)

    SectionLabel("CONVERSATION")
    ToggleRow("Continuous conversation", "After answering, listen ~6 s for a follow-up without the wake phrase", continuous) {
        settings.setContinuous(it)
    }
    ToggleRow("Interrupt by voice", "Say the wake phrase while $MUSE_NAME talks to cut in", bargeIn) { settings.setBargeIn(it) }
    ToggleRow("Pause on low battery", "Stop listening below 15% unless charging", lowBattery) { settings.setLowBatteryPause(it) }
    VoiceSourcePicker(settings, advanced = true)
    SystemVoicePicker(systemVoice, preferNetwork, settings)
    Body("Say \"stop\" or \"cancel\" at any time. When $MUSE_NAME needs approval it asks \"Should I go ahead?\"; answer yes or no.")

    if (modelState == VoskModelStore.State.Ready) WakeTester(phrase, micGranted) { askMic.launch(Manifest.permission.RECORD_AUDIO) }

    SectionLabel("BATTERY & PRIVACY")
    val onDeviceSpeech = remember { dev.arc.launcher.data.voice.SpeechPrivacy.onDeviceRecognition(ctx) }
    Body(
        "Listening uses the microphone continuously but only runs the recogniser when sound is detected, so a quiet room " +
            "costs very little. Expect a few percent per day in \"always\" mode; \"on home\" and \"while charging\" cost less. " +
            dev.arc.launcher.data.voice.SpeechPrivacy.settingsLine(onDeviceSpeech)
    )
}

/** The one-time wake-word model: installed (with Delete), downloading (with progress), or the download offer. */
@Composable
private fun ModelDownload(modelState: VoskModelStore.State, models: VoskModelStore) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    when (val s = modelState) {
        VoskModelStore.State.Ready -> Row(verticalAlignment = Alignment.CenterVertically) {
            Body("Installed · works without internet", Modifier.weight(1f))
            HudChip("DELETE", color = c.danger) { VoiceService.stop(ctx); models.delete() }
        }
        is VoskModelStore.State.Downloading -> Column {
            Body("Downloading… ${(s.fraction * 100).toInt()}%")
            Meter(s.fraction)
        }
        else -> Column {
            if (s is VoskModelStore.State.Failed) Body(s.message)
            Body(
                "The wake word runs fully on this phone using Vosk's small English model (Apache-2.0). " +
                    "It's a one-time ${VoskModelStore.MODEL_MB} MB download from alphacephei.com."
            )
            HudChip("⇩ DOWNLOAD MODEL (${VoskModelStore.MODEL_MB} MB)", Modifier.padding(top = 8.dp)) {
                val app = ctx.applicationContext
                models.startDownload { ok -> if (ok) VoiceService.ensureRunning(app) }
            }
        }
    }
}

/**
 * The system (Android TTS) voice: "Auto" or one of the installed voices, online voices on/off, and a
 * preview. The voice list comes from the Muse's TTS, which starts asynchronously, so it's re-read briefly.
 */
@Composable
private fun SystemVoicePicker(selected: String?, preferNetwork: Boolean, settings: VoiceSettings) {
    val locale by settings.locale.collectAsStateWithLifecycle()
    var voices by remember(locale) { mutableStateOf(VoiceHooks.muse?.systemVoices().orEmpty()) }
    LaunchedEffect(locale) {
        repeat(10) {
            if (voices.isNotEmpty()) return@LaunchedEffect
            delay(500)
            voices = VoiceHooks.muse?.systemVoices().orEmpty()
        }
    }
    SectionLabel("PHONE VOICE")
    FlowRow(Modifier.padding(top = 4.dp)) {
        val chip = Modifier.padding(end = 8.dp, bottom = 8.dp)
        HudChip("AUTO", chip, selected = selected == null) { settings.setSystemVoiceName(null) }
        voices.forEach { (name, label) ->
            HudChip(label, chip, selected = name == selected) { settings.setSystemVoiceName(name) }
        }
        HudChip("▶ PREVIEW", chip) { VoiceHooks.muse?.preview(sampleSentence(settings.effectiveLocale().language)) }
    }
    if (voices.isEmpty()) Body("No system voices found yet. Install one in Android's text-to-speech settings.")
    if (settings.source.value == VoiceSource.CLOUD) Body("Used when the cloud voice can't speak (offline, no balance, or a language Kokoro doesn't speak).")
    ToggleRow(
        "Use online voices when available (more natural)",
        "Answers are sent as text to Google's speech servers to be spoken; needs internet, falls back to an offline voice",
        preferNetwork,
    ) {
        settings.setPreferNetworkVoice(it)
    }
}

/** A sample sentence in [language] for ▶ Preview, so a Spanish voice is heard speaking Spanish. */
private fun sampleSentence(language: String): String = when (language) {
    "es" -> "Hola, soy $MUSE_NAME. Así es como sueno."
    "fr" -> "Bonjour, je suis $MUSE_NAME. Voici ma voix."
    "de" -> "Hallo, ich bin $MUSE_NAME. So klinge ich."
    "it" -> "Ciao, sono $MUSE_NAME. Ecco come suono."
    "pt" -> "Olá, eu sou o $MUSE_NAME. É assim que eu falo."
    "hi" -> "नमस्ते, मैं $MUSE_NAME हूँ। मेरी आवाज़ ऐसी है।"
    "ja" -> "こんにちは、$MUSE_NAME です。こんな声で話します。"
    "zh" -> "你好，我是 $MUSE_NAME。这是我的声音。"
    "ar" -> "مرحبا، أنا $MUSE_NAME. هكذا يبدو صوتي."
    "ur" -> "سلام، میں $MUSE_NAME ہوں۔ میری آواز ایسی ہے۔"
    "ru" -> "Привет, я $MUSE_NAME. Вот так звучит мой голос."
    "tr" -> "Merhaba, ben $MUSE_NAME. Sesim böyle."
    "nl" -> "Hallo, ik ben $MUSE_NAME. Zo klink ik."
    "ko" -> "안녕하세요, 저는 $MUSE_NAME 입니다. 제 목소리는 이렇습니다."
    else -> "Hi, I'm $MUSE_NAME. This is how I sound."
}

/**
 * VOICE SOURCE: Cloud (premium Kokoro on the user's own key) or Phone (free). Picking Cloud checks it once right
 * away, so a missing balance shows here rather than as a silent fallback later.
 */
@Composable
private fun VoiceSourcePicker(settings: VoiceSettings, advanced: Boolean) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val source by settings.source.collectAsStateWithLifecycle()
    val ai = remember { AiSettings.get(ctx) }
    val aiConfig by ai.config.collectAsStateWithLifecycle()
    val secrets = remember { SecureStore(ctx) }
    val useAiKey by settings.cloudUseAiKey.collectAsStateWithLifecycle()
    val baseUrl by settings.cloudBaseUrl.collectAsStateWithLifecycle()
    val model by settings.cloudModel.collectAsStateWithLifecycle()
    val cloudVoice by settings.cloudVoice.collectAsStateWithLifecycle()
    val locale by settings.locale.collectAsStateWithLifecycle()
    // null = not checked yet; "" = checking; "ok" = working; anything else = the problem.
    var status by remember { mutableStateOf<String?>(VoiceHooks.muse?.cloudVoiceProblem()) }
    var showVoices by remember { mutableStateOf(false) }

    fun check() {
        VoiceHooks.muse?.cloudVoiceChanged()
        status = ""
        scope.launch { status = VoiceHooks.muse?.let { it.testCloudVoice() ?: "ok" } ?: "Open $MUSE_NAME once, then try again" }
    }

    if (advanced) {
        if (source == VoiceSource.CLOUD) CloudVoiceKeyAndServer(settings, useAiKey, baseUrl, model, aiConfig.provider, secrets, ::check) { status = null }
        return
    }
    SectionLabel("VOICE")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VoiceSource.entries.forEach { s ->
            HudChip(s.title.uppercase(), selected = s == source) {
                settings.setSource(s)
                if (s == VoiceSource.CLOUD) check()
            }
        }
        HudChip("▶ PREVIEW") { VoiceHooks.muse?.preview(sampleSentence(settings.effectiveLocale().language)) }
    }
    if (source != VoiceSource.CLOUD) {
        Body("Phone is free. Cloud is a premium voice from OpenCode Zen on your own key: about \$1 for 6,000 spoken answers, sent as text to be spoken.")
        return
    }
    Body("About \$1 for 6,000 spoken answers, paid from your OpenCode Zen balance. Each answer is sent as text to the voice server (Advanced) to be spoken.")
    when (val st = status) {
        null -> Unit
        "" -> HudText("CHECKING…", Modifier.padding(top = 6.dp), color = c.textDim, size = 11.sp)
        "ok" -> HudText("✓ WORKING", Modifier.padding(top = 6.dp), color = c.accent, size = 11.sp)
        else -> Body("$st. $MUSE_NAME uses the phone voice until it works.", Modifier, c.danger)
    }

    // Voice: a chip that opens the list, so seventeen names don't crowd the section.
    val language = settings.effectiveLocale().language.ifEmpty { "en" }
    val options = CloudVoices.forLanguage(language)
    val effective = CloudVoices.pick(language, settings.effectiveLocale().country, cloudVoice)
    if (effective == null) {
        Body("Kokoro doesn't speak ${SystemVoice.displayName(language)}; $MUSE_NAME uses the phone voice for it.")
    } else {
        FlowRow(Modifier.padding(top = 8.dp)) {
            val chip = Modifier.padding(end = 8.dp, bottom = 8.dp)
            HudChip("VOICE: ${CloudVoices.label(effective).uppercase()} ${if (showVoices) "▴" else "▾"}", chip) { showVoices = !showVoices }
            if (showVoices) options.forEach { id ->
                HudChip(CloudVoices.label(id), chip, selected = id == effective) { settings.setCloudVoice(id); showVoices = false }
            }
        }
    }

    LaunchedEffect(locale) { showVoices = false }
}

/** Advanced cloud-voice options: which key pays for it and which server speaks. */
@Composable
private fun CloudVoiceKeyAndServer(
    settings: VoiceSettings,
    useAiKey: Boolean,
    baseUrl: String,
    model: String,
    provider: dev.arc.launcher.data.ai.ProviderKind,
    secrets: SecureStore,
    check: () -> Unit,
    onCleared: () -> Unit,
) {
    val c = LocalArc.current
    var ownKeyMask by remember { mutableStateOf(secrets.getNamed(VoiceSettings.CLOUD_KEY_SLOT)?.let(SecureStore::mask)) }
    SectionLabel("CLOUD VOICE KEY")
    val reusable = CloudVoiceKey.reusable(provider)
    if (reusable) {
        ToggleRow("Use my OpenCode key", "The key from your AI provider settings (needs OpenCode Zen balance)", useAiKey) {
            settings.setCloudUseAiKey(it)
            check()
        }
    }
    if (!reusable || !useAiKey) {
        var draft by remember { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(draft, { draft = it }, ownKeyMask ?: "Paste an OpenCode key", Modifier.weight(1f), secret = true)
            HudChip("SAVE", Modifier.padding(start = 8.dp)) {
                if (draft.isNotBlank()) {
                    secrets.putNamed(VoiceSettings.CLOUD_KEY_SLOT, draft)
                    ownKeyMask = SecureStore.mask(draft.trim())
                    draft = ""
                    check()
                }
            }
            if (ownKeyMask != null) HudChip("CLEAR", Modifier.padding(start = 8.dp), color = c.danger) {
                secrets.clearNamed(VoiceSettings.CLOUD_KEY_SLOT)
                ownKeyMask = null
                VoiceHooks.muse?.cloudVoiceChanged()
                onCleared()
            }
        }
        Body("Stored encrypted with this phone's hardware keystore; never backed up.")
    }

    SectionLabel("CLOUD VOICE SERVER")
    var urlDraft by remember(baseUrl) { mutableStateOf(baseUrl) }
    var modelDraft by remember(model) { mutableStateOf(model) }
    Field(urlDraft, { urlDraft = it }, "Base URL", Modifier.fillMaxWidth())
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Field(modelDraft, { modelDraft = it }, "Model", Modifier.weight(1f))
        HudChip("SAVE & TEST", Modifier.padding(start = 8.dp)) {
            settings.setCloudBaseUrl(urlDraft)
            settings.setCloudModel(modelDraft)
            check()
        }
    }
    Body("Any OpenAI-compatible speech API (POST /audio/speech, 24 kHz PCM) at an https:// address; plain http:// only for a keyless server on your own Wi-Fi. Default: OpenCode Zen, kokoro-82m.")
}

/**
 * LANGUAGE: what Andy listens for, answers in and speaks with. "Phone's language" by default; otherwise a
 * searchable list of the languages the phone's speech engine has voices for, then an accent (country).
 */
@Composable
private fun LanguagePicker(settings: VoiceSettings) {
    val c = LocalArc.current
    val tag by settings.locale.collectAsStateWithLifecycle()
    var options by remember { mutableStateOf(VoiceHooks.muse?.systemVoiceOptions().orEmpty()) }
    LaunchedEffect(Unit) {
        repeat(10) {
            if (options.isNotEmpty()) return@LaunchedEffect
            delay(500)
            options = VoiceHooks.muse?.systemVoiceOptions().orEmpty()
        }
    }
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val languages = remember(options) { SystemVoice.languages(options) }
    val language = tag?.let { java.util.Locale.forLanguageTag(it).language }
    val phoneLanguage = java.util.Locale.getDefault().getDisplayLanguage(java.util.Locale.ENGLISH)

    SectionLabel("LANGUAGE")
    Body("$MUSE_NAME listens, answers and speaks in: ${tag?.let(SystemVoice::displayName) ?: "the phone's language ($phoneLanguage)"}")
    FlowRow(Modifier.padding(top = 8.dp)) {
        val chip = Modifier.padding(end = 8.dp, bottom = 8.dp)
        HudChip("PHONE'S LANGUAGE", chip, selected = tag == null) { settings.setLocale(null); open = false }
        HudChip(if (open) "CHOOSE ▴" else "CHOOSE ▾", chip, selected = if (tag != null) true else null) { open = !open }
    }
    if (open) {
        Field(query, { query = it }, "Search languages", Modifier.fillMaxWidth())
        val shown = SystemVoice.search(languages, query)
        FlowRow(Modifier.padding(top = 8.dp)) {
            shown.take(60).forEach { l ->
                val label = if (l.name.equals(l.englishName, ignoreCase = true)) l.englishName else "${l.englishName} · ${l.name}"
                HudChip(label, Modifier.padding(end = 8.dp, bottom = 8.dp), selected = l.code == language) {
                    settings.setLocale(l.code)
                    open = false
                    query = ""
                }
            }
        }
        if (languages.isEmpty()) Body("Loading the phone's voices…")
        else if (shown.isEmpty()) Body("No voice on this phone speaks that. Add languages in Android's text-to-speech settings.")
    }
    if (language != null) {
        val accents = remember(options, language) { SystemVoice.accents(options, language) }
        if (accents.size > 1) {
            SectionLabel("ACCENT")
            val country = java.util.Locale.forLanguageTag(tag!!).country
            FlowRow(Modifier.padding(top = 4.dp)) {
                val chip = Modifier.padding(end = 8.dp, bottom = 8.dp)
                HudChip("ANY", chip, selected = country.isEmpty()) { settings.setLocale(language) }
                accents.forEach { (code, name) ->
                    HudChip(name, chip, selected = code == country) { settings.setLocale("$language-$code") }
                }
            }
        }
    }
    HudText("The wake word stays English (its offline model only knows English).", Modifier.padding(top = 6.dp), color = c.textDim, size = 11.sp)
}

/** A one-line text field in the settings style; [secret] hides what's typed. */
@Composable
private fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, secret: Boolean = false) {
    val c = LocalArc.current
    androidx.compose.foundation.layout.Box(modifier.border(1.dp, c.textDim.copy(alpha = .5f), Shapes.s).padding(12.dp)) {
        if (value.isEmpty()) BasicText(hint, style = TextStyle(color = c.textDim, fontSize = 15.sp))
        BasicTextField(
            value, onChange, Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = TextStyle(color = c.text, fontSize = 15.sp),
            cursorBrush = SolidColor(c.accent),
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri, imeAction = ImeAction.Done),
        )
    }
}

/** Live tester: shows the mic level and flashes when the phrase is heard. Runs for up to 30 s. */
@SuppressLint("MissingPermission")
@Composable
private fun WakeTester(phrase: String, micGranted: Boolean, askMic: () -> Unit) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    var testing by remember { mutableStateOf(false) }
    val level = remember { mutableFloatStateOf(0f) }
    var hits by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(testing) {
        if (!testing) return@LaunchedEffect
        // When the service is already listening, mirror it instead of opening a second microphone.
        if (VoiceHooks.listenState.value == ListenState.LISTENING) {
            val start = VoiceHooks.wakeCount.value
            val until = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < until) {
                level.floatValue = VoiceHooks.wakeLevel.value
                hits = VoiceHooks.wakeCount.value - start
                delay(80)
            }
            testing = false
            return@LaunchedEffect
        }
        status = "Loading model…"
        val model = VoskModelStore.get(ctx).load()
        if (model == null) { status = "Couldn't load the model"; testing = false; return@LaunchedEffect }
        status = "Say \"$phrase\""
        withContext(Dispatchers.Default) {
            val engine = VoskWakeWord(model, phrase)
            val pipeline = WakePipeline(engine)
            val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME_SAMPLES * 4))
            val frame = ShortArray(FRAME_SAMPLES)
            val until = System.currentTimeMillis() + 30_000
            try {
                rec.startRecording()
                while (currentCoroutineContext().isActive && System.currentTimeMillis() < until) {
                    val n = rec.read(frame, 0, frame.size)
                    if (n <= 0) break
                    if (pipeline.feed(frame, n)) hits++
                    level.floatValue = pipeline.level
                }
            } finally {
                runCatching { rec.stop() }; rec.release(); engine.close()
            }
        }
        level.floatValue = 0f
        testing = false
    }

    SectionLabel("TEST THE WAKE PHRASE")
    Row(verticalAlignment = Alignment.CenterVertically) {
        HudChip(if (testing) "■ STOP" else "▶ TEST", selected = testing) {
            if (!micGranted) askMic() else { hits = 0; testing = !testing }
        }
        HudText(
            when {
                hits > 0 -> "✓ HEARD IT ×$hits"
                testing -> status.uppercase()
                else -> "30-SECOND CHECK"
            },
            Modifier.padding(start = 12.dp),
            color = if (hits > 0) c.accent else c.textDim,
            size = 11.sp,
        )
    }
    if (testing) Meter(level.floatValue, Modifier.padding(top = 8.dp))
}

@Composable
private fun Meter(fraction: Float, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(c.textDim.copy(alpha = .25f), cornerRadius = r)
        drawRoundRect(c.accent, size = size.copy(width = size.width * fraction.coerceIn(0f, 1f)), cornerRadius = r)
    }
}

@Composable
private fun Body(text: String, modifier: Modifier = Modifier, color: androidx.compose.ui.graphics.Color? = null) =
    BasicText(text, modifier.padding(top = 6.dp), style = TextStyle(color = color ?: LocalArc.current.textDim, fontSize = 13.sp))

/** Small pulsing-free dot for the Muse orb/face: lit while the wake word is armed. Static, no frames. */
@Composable
fun WakeArmedDot(modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val state by VoiceHooks.listenState.collectAsStateWithLifecycle()
    if (!state.listening) return
    androidx.compose.foundation.layout.Box(modifier.size(8.dp).background(c.accent, Shapes.pill))
}

/** How fast Andy talks: three plain steps instead of a slider (big targets, no fiddly values). */
@Composable
private fun SpeedPicker(settings: VoiceSettings) {
    val rate by settings.speechRate.collectAsStateWithLifecycle()
    Body("Speed")
    FlowRow(Modifier.padding(top = 4.dp)) {
        val chip = Modifier.padding(end = 8.dp, bottom = 8.dp)
        listOf("SLOWER" to 0.85f, "NORMAL" to 1.0f, "FASTER" to 1.2f).forEach { (label, r) ->
            HudChip(label, chip, selected = kotlin.math.abs(rate - r) < 0.05f) {
                settings.setSpeechRate(r)
                VoiceHooks.muse?.preview(sampleSentence(settings.effectiveLocale().language))
            }
        }
    }
}
