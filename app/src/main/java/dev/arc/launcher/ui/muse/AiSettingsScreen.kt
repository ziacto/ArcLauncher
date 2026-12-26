@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.muse

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.data.ai.AiConfig
import dev.arc.launcher.data.ai.AiError
import dev.arc.launcher.data.ai.AiFeature
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.Check
import dev.arc.launcher.data.ai.ConnectFlow
import dev.arc.launcher.data.ai.ConnectState
import dev.arc.launcher.data.ai.ConsentKind
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.data.ai.OpenCodeConnect
import dev.arc.launcher.data.ai.OpenCodeProbe
import dev.arc.launcher.data.ai.Price
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.SecureStore
import dev.arc.launcher.data.ai.Tally
import dev.arc.launcher.data.ai.UsageFeature
import dev.arc.launcher.data.ai.UsageMeter
import dev.arc.launcher.data.contacts.ContactPrefs
import dev.arc.launcher.data.vision.VisionRoute
import dev.arc.launcher.data.vision.VisionSettings
import dev.arc.launcher.data.voice.VoiceHooks
import dev.arc.launcher.data.voice.VoiceSettings
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.ToggleRow
import dev.arc.launcher.ui.consent.rememberConsentGate
import dev.arc.launcher.ui.glassSurface
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Mono
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.pageEdgeFade
import dev.arc.launcher.ui.theme.skinScreen
import kotlinx.coroutines.launch

/**
 * AI & Andy settings, simple first: one status card (connected, or Connect OpenCode), then four plain sections
 * (Voice, What Andy can do, Cost, Privacy) and everything technical folded under Advanced.
 */
@Composable
fun AiSettingsScreen(visible: Boolean, onClose: () -> Unit) {
    val skin = currentSkin()
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
        SkinScope(skin) {
            Box(Modifier.fillMaxSize().skinScreen(skin).pointerInput(Unit) { detectTapGestures { } }, contentAlignment = Alignment.TopCenter) {
                AiSettingsContent(onClose)
            }
        }
    }
}

/** The page itself (no enter/exit animation), so screenshot tests can render it directly. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun AiSettingsContent(onClose: () -> Unit, startAdvanced: Boolean = false) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val settings = remember { AiSettings.get(ctx) }
    val secrets = remember { SecureStore(ctx) }
    val config by settings.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var masked by remember(config.provider) { mutableStateOf(secrets.masked(config.provider)) }
    var advanced by remember { mutableStateOf(startAdvanced) }
    val advancedAnchor = remember { BringIntoViewRequester() }
    val openAdvanced: () -> Unit = {
        advanced = true
        scope.launch { kotlinx.coroutines.delay(120); advancedAnchor.bringIntoView() }
    }

    // The title stays pinned (like Settings) while the page scrolls under it.
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.padding(start = Space.gutter, end = Space.gutter, top = Space.screenTop)) {
            SkinTitle("AI & $MUSE_NAME", onClick = onClose)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .pageEdgeFade().verticalScroll(rememberScrollState()).padding(start = Space.gutter, end = Space.gutter, bottom = Space.xl),
        ) {
            val hasKey = remember(config.provider, masked) { secrets.has(config.provider) }
            StatusCard(config, ready = config.provider != ProviderKind.NONE && (!config.provider.needsKey || hasKey), onAnotherProvider = openAdvanced)

            Group("Voice", "How $MUSE_NAME listens and sounds.") {
                dev.arc.launcher.ui.voice.VoiceSection()
                ToggleRow("Speak answers", "$MUSE_NAME reads replies aloud", config.speak) { on -> settings.update { it.copy(speak = on) } }
            }

            Group("What $MUSE_NAME can do", "Help on screen, and quick jobs done for you.") {
                CapabilitiesBody()
                AiFeature.entries.forEach { f ->
                    ToggleRow(f.title, f.subtitle, f in config.features) { on ->
                        settings.update { it.copy(features = if (on) it.features + f else it.features - f) }
                    }
                }
                CallDirectlyRow()
            }

            Group("Cost", "Stay free, or set a monthly limit.") { UsageSection(details = false) }

            Group("Privacy", "What $MUSE_NAME keeps, what it sends, and your controls.") { PrivacyBody(config) }

            // ADVANCED: folded away; "Use another provider" opens it.
            Row(
                Modifier.fillMaxWidth().padding(top = Space.xl).bringIntoViewRequester(advancedAnchor)
                    .heightIn(min = Space.titleRow).clickable(role = androidx.compose.ui.semantics.Role.Button) { advanced = !advanced }
                    .semantics { stateDescription = if (advanced) "Expanded" else "Collapsed" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    BasicText("Advanced", style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 18.sp))
                    BasicText(
                        "Provider, models, addresses, keys and fine-tuning.",
                        Modifier.padding(top = 2.dp), style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp),
                    )
                }
                HudText(if (advanced) "▴" else "▾", color = c.textDim, size = 16.sp)
            }
            if (advanced) {
                Column(Modifier.fillMaxWidth().padding(top = Space.s).glassSurface().padding(horizontal = Space.l, vertical = Space.s)) {
                    AdvancedBody(config, masked) { masked = it }
                }
            }
        }
    }
}

/** One plain section: a title, one short line of what it's for, and its options on a glass card. */
@Composable
private fun Group(title: String, description: String, content: @Composable () -> Unit) {
    val c = LocalArc.current
    Column(Modifier.fillMaxWidth().padding(top = Space.xl)) {
        BasicText(title, Modifier.semantics { heading() }, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 18.sp))
        BasicText(description, Modifier.padding(top = 2.dp), style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp))
        Column(Modifier.fillMaxWidth().padding(top = Space.m).glassSurface().padding(horizontal = Space.l, vertical = Space.s)) {
            content()
        }
    }
}

/**
 * The status card: "Andy is ready · OpenCode · model" or "Connect your AI" with the one primary action
 * (Connect OpenCode) and "Use another provider". The OpenCode connect steps show inside it.
 */
@Composable
private fun StatusCard(config: AiConfig, ready: Boolean, onAnotherProvider: () -> Unit) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val flow = remember { openCodeFlow(ctx.applicationContext) }
    val state by flow.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { flow.onResumed() }
    // Connecting OpenCode sends requests to OpenCode: the AI data disclosure first (once per version).
    val consent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.AI_DATA)
    fun open(url: String) = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    val connect = { consent.ask("OpenCode") { open(flow.start()) } }

    Column(Modifier.fillMaxWidth().padding(top = Space.m).glassSurface(level = dev.arc.launcher.ui.GlassLevel.Card, selected = ready).padding(Space.sheet)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(if (ready) c.accent else c.textDim.copy(alpha = .6f), Shapes.pill))
            BasicText(
                if (ready) "$MUSE_NAME is ready" else "Connect your AI",
                Modifier.padding(start = Space.m).semantics { heading() },
                style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 22.sp),
            )
        }
        if (ready) {
            BasicText(
                "${providerName(config.provider)} · ${config.effectiveModel}",
                Modifier.padding(top = Space.xs, start = 22.dp),
                style = TextStyle(fontFamily = Mono, color = c.textDim, fontSize = 13.sp),
            )
        } else {
            BasicText(
                "$MUSE_NAME uses your own AI to talk and help. Nothing is sent anywhere until you connect one. " +
                    "OpenCode is the easiest: tap Connect, copy your key, come back.",
                Modifier.padding(top = Space.s),
                style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 14.sp),
            )
            HudChip("CONNECT OPENCODE", Modifier.fillMaxWidth().padding(top = Space.l), primary = true) { connect() }
            HudChip("USE ANOTHER PROVIDER", Modifier.fillMaxWidth().padding(top = Space.s), selected = false) { onAnotherProvider() }
        }
        OpenCodeSteps(state, flow, scope, consent) { open(it) }
        if (ready && state == ConnectState.Idle) {
            Row(Modifier.padding(top = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                TestConnectionChip(config)
                HudChip("CHANGE PROVIDER", selected = false) { onAnotherProvider() }
            }
        }
    }
}

/** "OpenCode Go (subscription)" → "OpenCode"; "Claude (Anthropic)" → "Claude". */
internal fun providerName(p: ProviderKind): String = when (p) {
    ProviderKind.OPENCODE_GO, ProviderKind.OPENCODE_ZEN -> "OpenCode"
    else -> p.label.substringBefore(" (")
}

/** Runs a one-line round trip and toasts the result. */
@Composable
private fun TestConnectionChip(config: AiConfig) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    HudChip(if (testing) "TESTING…" else "TEST", icon = Icons.Filled.PlayArrow) {
        if (testing) return@HudChip
        testing = true
        scope.launch {
            val msg = try {
                val r = LlmClient.create(config, SecureStore(ctx).get(config.provider), feature = UsageFeature.SETUP).testConnection()
                "Working · ${r.model} answered in ${r.latencyMs} ms"
            } catch (e: AiError) {
                "Not working: ${e.message}"
            }
            testing = false
            dev.arc.launcher.ui.HudToast.show(ctx, msg)
        }
    }
}

/** What Andy can do: guide-mode screen help, the jobs it does directly, the camera and Learn. */
@Composable
private fun CapabilitiesBody() {
    if (!dev.arc.launcher.BuildFlags.AUTONOMOUS_AGENT) {
        Body(
            "$MUSE_NAME shows you where to tap and waits for you; it never taps for you. It still does quick jobs itself: " +
                "alarms, timers, calendar events, message drafts, opening apps, web search and directions."
        )
    }
    dev.arc.launcher.ui.agent.AgentSection()
    Capability("Explain this screen", "Ask \"what is this?\" and $MUSE_NAME reads the screen and explains it (needs Screen help).")
    Capability("Camera", "Ask \"what am I looking at?\" to take a photo; $MUSE_NAME explains it. Only that photo is sent.")
    Capability("Learn summaries", "Tap AI SUMMARY on an article or headline in Learn for a short summary in your language.")
}

/**
 * "Call directly from the arc", off by default: a tap on a contact (or "call <name>") opens the dialer with the number
 * filled in. This switch is the only place AI Andy shows the call explainer and asks for CALL_PHONE.
 */
@Composable
private fun CallDirectlyRow() {
    val ctx = LocalContext.current
    val prefs = remember { ContactPrefs(ctx) }
    fun granted() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
    var on by remember { mutableStateOf(prefs.callDirect) }
    val gate = rememberConsentGate(ConsentKind.CALL_PHONE)
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        prefs.callDirect = ok
        on = ok
    }
    ToggleRow(
        "Call directly from the arc",
        "Off: tapping a contact or saying \"call\" opens the dialer with the number; you press call",
        on && granted(),
    ) { want ->
        when {
            !want -> { prefs.callDirect = false; on = false }
            granted() -> { prefs.callDirect = true; on = true }
            else -> gate.ask { request.launch(Manifest.permission.CALL_PHONE) }
        }
    }
}

@Composable
private fun Capability(title: String, text: String) {
    val c = LocalArc.current
    Column(Modifier.fillMaxWidth().padding(vertical = Space.s).semantics(mergeDescendants = true) {}) {
        HudText(title.uppercase(), size = 13.sp, maxLines = 2)
        BasicText(text, Modifier.padding(top = 3.dp), style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp))
    }
}

/** Privacy: the dashboard and policy, the notification switch, what's sent, memory and reported answers. */
@Composable
private fun PrivacyBody(config: AiConfig) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val settings = remember { AiSettings.get(ctx) }
    val memory by settings.memory.collectAsStateWithLifecycle()
    var dashboard by remember { mutableStateOf(false) }
    FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        HudChip("PRIVACY & DATA", icon = dev.arc.launcher.ui.theme.ArcIcons.PrivacyShield) { dashboard = true }
        HudChip("PRIVACY POLICY", color = c.textDim, icon = dev.arc.launcher.ui.theme.ArcIcons.OpenExternal) {
            dev.arc.launcher.ui.overlay.showPrivacyPolicy()
        }
    }
    ToggleRow(
        "Never send notification text",
        "Digest and \"what did I miss\" stay off until you allow this",
        config.neverSendNotifications,
    ) { on -> settings.update { it.copy(neverSendNotifications = on) } }
    Body(
        "Sent to your AI: what you say or type, the time, the facts below and results you ask for (like your next events). " +
            "Only while you get screen help: the text on that screen. Voice becomes text on this phone where supported."
    )

    SectionLabel("MEMORY [${memory.size}]")
    if (memory.isEmpty()) Body("Nothing yet. Say \"remember that I start work at 9\".")
    memory.forEach { fact ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText(fact, Modifier.weight(1f), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp))
            HudText(
                "FORGET",
                Modifier.heightIn(min = Space.titleRow).clickable { settings.forget(fact) }.padding(horizontal = Space.m, vertical = Space.m),
                color = c.accent, size = 11.sp,
            )
        }
    }
    if (memory.isNotEmpty()) HudChip("WIPE MEMORY", Modifier.padding(top = Space.s), color = c.danger) { settings.wipeMemory() }

    ReportHistory()
    if (dashboard) dev.arc.launcher.ui.privacy.PrivacyDashboard(onClose = { dashboard = false })
}

/** Answers the user flagged ("Report this answer"): how many, the latest few, and Clear. */
@Composable
private fun ReportHistory() {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val store = remember { dev.arc.launcher.data.ai.AnswerReports.get(ctx) }
    var reports by remember { mutableStateOf(store.all()) }
    var open by remember { mutableStateOf(false) }
    SectionLabel("REPORTED ANSWERS [${reports.size}]")
    if (reports.isEmpty()) {
        Body("None. Tap the flag under any answer to report it to us.")
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        HudChip(if (open) "HIDE" else "VIEW", selected = false) { open = !open }
        HudChip("CLEAR", color = c.danger) { store.clear(); reports = emptyList() }
    }
    if (open) {
        val fmt = remember { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM) }
        reports.asReversed().take(10).forEach { r ->
            Body("${fmt.format(java.util.Date(r.at))} · ${r.reason.label} · ${r.source.label}: ${r.answer.take(80)}")
        }
    }
}

/** Everything technical: provider, model, address, key, OpenCode extras, vision model, voice and screen-help fine-tuning. */
@Composable
private fun AdvancedBody(config: AiConfig, masked: String?, onMasked: (String?) -> Unit) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val settings = remember { AiSettings.get(ctx) }
    val secrets = remember { SecureStore(ctx) }
    var keyDraft by remember(config.provider) { mutableStateOf("") }
    // Saving a key is the moment data can start flowing to a provider: the AI data disclosure comes first.
    val consent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.AI_DATA)

    SectionLabel("PROVIDER")
    Body(
        "Cloud providers bill your key (usually a few cents a day for voice use). Ollama or LM Studio on your own computer is free and private."
    )
    FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        ProviderKind.entries.forEach { p ->
            HudChip(p.label.uppercase(), selected = config.provider == p) {
                settings.update { it.copy(provider = p, model = "", baseUrl = "") }
            }
        }
    }

    if (config.provider == ProviderKind.OPENCODE_GO || config.provider == ProviderKind.OPENCODE_ZEN || config.provider == ProviderKind.NONE) {
        OpenCodeExtras()
    }

    if (config.provider != ProviderKind.NONE) {
        SectionLabel("MODEL")
        Field(config.model, config.provider.defaultModel.ifEmpty { "model name" }) { v -> settings.update { it.copy(model = v) } }
        if (config.provider.suggestions.isNotEmpty()) {
            FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                config.provider.suggestions.forEach { m ->
                    HudChip(m, selected = config.effectiveModel == m) { settings.update { it.copy(model = m) } }
                }
            }
            if (config.provider == ProviderKind.CLAUDE) {
                Body("Haiku is fastest and cheapest for voice; Sonnet and Opus reason more deeply but answer slower.")
            }
        }
        CheapestModelNote(config)

        SectionLabel("VISION MODEL")
        val vision = remember { VisionSettings.get(ctx) }
        var visionDraft by remember { mutableStateOf(vision.modelOverride) }
        Field(visionDraft, "Same as chat (automatic)") { v -> visionDraft = v; vision.modelOverride = v }
        Body("The model that reads photos and screenshots. Leave empty to pick one automatically.")

        if (config.provider.needsBaseUrl) {
            SectionLabel("ADDRESS")
            Field(config.baseUrl, config.provider.defaultBaseUrl.ifEmpty { "https://…" }, KeyboardType.Uri) { v ->
                settings.update { it.copy(baseUrl = v.trim()) }
            }
            Body("http:// is allowed only for a computer on your own Wi-Fi, without a key. Anything else must be https://.")
        }

        if (config.provider.needsKey) {
            SectionLabel("API KEY")
            masked?.let { Body("Saved: $it  (stored encrypted on this phone, never backed up)") }
            Field(keyDraft, if (masked == null) "Paste your key" else "Paste a new key to replace it", KeyboardType.Password, secret = true) { keyDraft = it }
            Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip("SAVE KEY") {
                    if (keyDraft.isBlank()) return@HudChip
                    consent.ask(config.provider.label) {
                        secrets.put(config.provider, keyDraft)
                        keyDraft = ""
                        onMasked(secrets.masked(config.provider))
                    }
                }
                if (masked != null) HudChip("REMOVE", color = c.danger) {
                    secrets.clear(config.provider)
                    onMasked(null)
                }
            }
        }

        SectionLabel("CONNECTION")
        TestConnectionChip(config)
    }

    dev.arc.launcher.ui.voice.VoiceSection(advanced = true)
    dev.arc.launcher.ui.agent.AgentSection(advanced = true)
    UsageSection(details = true)
}

/** "Prefer the cheapest model for each job": which model answers chat and which one reads photos. */
@Composable
private fun CheapestModelNote(config: AiConfig) {
    val ctx = LocalContext.current
    val vision = when (val r = VisionRoute.resolve(config, VisionSettings.get(ctx).modelOverride)) {
        is VisionRoute.WithImage -> r.config.effectiveModel
        else -> "none (the camera sends only what the phone recognised)"
    }
    Body(
        "Prefer the cheapest model for each job. Chat and phone tasks: ${config.effectiveModel}. Photos and screenshots: " +
            "$vision." + if (config.provider == ProviderKind.OPENCODE_GO) " Both are included in your Go subscription." else ""
    )
}

/** Process-wide, so the flow survives the screen being redrawn while the browser is in front. */
@Volatile private var connectFlow: ConnectFlow? = null

/**
 * Starts "Connect OpenCode" from elsewhere (onboarding, Andy's panel): opens the OpenCode console in the browser.
 * The caller also opens AI & ANDY settings, whose OpenCode section asks "Use the key you copied?" on return.
 */
fun beginOpenCodeConnect(context: Context) {
    val url = openCodeFlow(context.applicationContext).start()
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun openCodeFlow(app: Context): ConnectFlow =
        connectFlow ?: ConnectFlow(
            // Only ever called from the "Use the key I copied" tap (see ConnectFlow.useCopiedKey).
            clipboard = { readClipboard(app) },
            save = { key ->
                SecureStore(app).put(ProviderKind.OPENCODE_GO, key)
                AiSettings.get(app).update { it.copy(provider = ProviderKind.OPENCODE_GO, model = OpenCodeConnect.CHAT_MODEL, baseUrl = "") }
                // The same key pays for the premium voice on Zen ("Use my OpenCode key").
                VoiceSettings.get(app).setCloudUseAiKey(true)
                VoiceHooks.muse?.cloudVoiceChanged()
                // Don't leave a secret on the clipboard for other apps.
                if (Build.VERSION.SDK_INT >= 28) runCatching { app.getSystemService(ClipboardManager::class.java)?.clearPrimaryClip() }
            },
            test = { key -> OpenCodeProbe().run(key) },
        ).also { connectFlow = it }

/** The OpenCode connect steps after "Connect": back from the browser, use the copied key, then what it unlocked. */
@Composable
private fun OpenCodeSteps(
    state: ConnectState,
    flow: ConnectFlow,
    scope: kotlinx.coroutines.CoroutineScope,
    consent: dev.arc.launcher.ui.consent.ConsentGate,
    open: (String) -> Unit,
) {
    val c = LocalArc.current
    val useKey = { consent.ask("OpenCode") { scope.launch { flow.useCopiedKey() } } }
    when (val s = state) {
        ConnectState.Idle -> {}
        ConnectState.InBrowser -> Body("Copy your key in the browser (it starts with oc_sk_), then come back.")
        ConnectState.AskToUse -> {
            Body("Use the OpenCode key you copied? AI Andy reads the clipboard only when you tap Use key.")
            Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip("USE KEY", primary = true) { useKey() }
                HudChip("NOT NOW", selected = false) { flow.dismiss() }
            }
        }
        is ConnectState.Invalid -> {
            Body("✕ ${s.message}")
            Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip("TRY AGAIN") { useKey() }
                HudChip("CANCEL", selected = false) { flow.dismiss() }
            }
        }
        ConnectState.Testing -> Body("Key saved (encrypted on this phone). Checking what it unlocks…")
        is ConnectState.Done -> {
            val ck = s.checklist
            Body(checkLine("AI chat (${OpenCodeConnect.CHAT_MODEL} on Go)", ck.ai))
            Body(checkLine("Vision (${OpenCodeConnect.VISION_MODEL})", ck.vision))
            Body(checkLine("Premium voice (Kokoro on Zen, \$0.99 per 1M characters)", ck.voice))
            Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                if (ck.voice == Check.NeedsBalance) HudChip("TOP UP") { open(OpenCodeConnect.TOP_UP_URL) }
                HudChip("DONE", color = c.textDim) { flow.dismiss() }
            }
        }
    }
}

/** Advanced OpenCode: what Go and Zen pay for, and "Use copied key" when the browser round trip was skipped. */
@Composable
private fun OpenCodeExtras() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val flow = remember { openCodeFlow(ctx.applicationContext) }
    val state by flow.state.collectAsStateWithLifecycle()
    val consent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.AI_DATA)
    SectionLabel("OPENCODE")
    Body("OpenCode Go (subscription) pays for chat and camera; OpenCode Zen credit pays for the premium voice. Already copied a key?")
    if (state == ConnectState.Idle) {
        HudChip("USE COPIED KEY", Modifier.padding(top = Space.s), selected = false) {
            consent.ask("OpenCode") { scope.launch { flow.useCopiedKey() } }
        }
    }
}

private fun checkLine(what: String, c: Check) = when (c) {
    Check.Ok -> "✓ $what"
    Check.NeedsBalance -> "• $what: needs balance. Top up to unlock the premium voice."
    is Check.Failed -> "✕ $what: ${c.reason}"
    is Check.Skipped -> "– $what: skipped (${c.reason})"
}

/** The clipboard's text. Called only from a user tap; the text is never shown or logged. */
private fun readClipboard(ctx: Context): String? {
    val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return null
    val clip = cm.primaryClip?.takeIf { it.itemCount > 0 } ?: return null
    return clip.getItemAt(0).coerceToText(ctx)?.toString()
}

/** Usage & cost: today and this month, top features, free mode, the monthly budget cap and the price table. */
@Composable
private fun UsageSection(details: Boolean) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val meter = remember { UsageMeter.get(ctx) }
    val version by meter.version.collectAsStateWithLifecycle()
    val today = remember(version) { meter.today() }
    val month = remember(version) { meter.month() }
    var showPrices by remember { mutableStateOf(false) }

    if (!details) {
        Body(summary("This month", month.total))
        ToggleRow(
            "Free mode",
            "No paid AI: instant commands, the phone voice and a model on your own computer still work",
            meter.freeMode,
        ) { meter.freeMode = it }
        ToggleRow("Monthly limit", "Switch to free mode when this month's cost reaches your limit", meter.budgetOn) { meter.budgetOn = it }
        if (meter.budgetOn) {
            var draft by remember(version) { mutableStateOf(Price.num(meter.budgetUsd)) }
            Field(draft, "Limit in US$", KeyboardType.Decimal) { v ->
                draft = v
                v.trim().removePrefix("$").toDoubleOrNull()?.takeIf { it >= 0 }?.let { meter.budgetUsd = it }
            }
            Body("Used ${UsageMeter.money(month.total.usd)} of ${UsageMeter.money(meter.budgetUsd)} this month.")
            if (meter.budgetReached()) Body("Limit reached: free mode is on until next month, or until you raise the limit.")
        }
        var usage by remember { mutableStateOf(false) }
        HudChip(if (usage) "HIDE USAGE" else "SEE USAGE", Modifier.padding(top = Space.s, bottom = Space.s), selected = false) { usage = !usage }
        if (usage) {
            Body(summary("Today", today.total))
            if (month.total.includedCalls > 0) Body("OpenCode Go calls are included in your subscription: counted here, not charged.")
            val top = month.top().filter { it.second.calls > 0 }
            if (top.isNotEmpty()) {
                Body("Top this month: " + top.joinToString(" · ") { (f, t) -> "${f.label} ${t.calls}× ${UsageMeter.money(t.usd)}" })
            }
            Body("Estimates from the provider's token counts; your provider's bill is what counts. Prices are in Advanced.")
        }
        return
    }

    SectionLabel("USAGE & COST")
    if (month.total.unpricedCalls > 0) Body("${month.total.unpricedCalls} calls used models with no price set, so the estimate leaves them out. Set prices below.")
    Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        HudChip(if (showPrices) "HIDE PRICES" else "EDIT PRICES") { showPrices = !showPrices }
        HudChip("RESET COUNTS", color = c.danger) { meter.reset() }
    }
    if (showPrices) {
        Body("US$ per 1M tokens: input / output / cached input. OpenCode Go models are included in the subscription.")
        val prices = remember(version) { meter.prices() }
        (prices.keys + month.byModel.keys.filter { it !in prices && it != OpenCodeConnect.VOICE_MODEL }).forEach { model ->
            var draft by remember(model, version) { mutableStateOf(prices[model]?.format().orEmpty()) }
            BasicText(model, Modifier.padding(top = Space.s), style = TextStyle(fontFamily = Mono, color = c.text, fontSize = 13.sp))
            Field(draft, "e.g. 0.12 / 0.48 / 0.0024", KeyboardType.Text) { v ->
                draft = v
                Price.parse(v)?.let { meter.setPrice(model, it) }
            }
        }
        var voiceDraft by remember(version) { mutableStateOf(Price.num(meter.voicePer1MChars)) }
        BasicText("Premium voice (US$ per 1M characters)", Modifier.padding(top = Space.s), style = TextStyle(fontFamily = Mono, color = c.text, fontSize = 13.sp))
        Field(voiceDraft, "0.99", KeyboardType.Decimal) { v ->
            voiceDraft = v
            v.trim().toDoubleOrNull()?.takeIf { it >= 0 }?.let { meter.voicePer1MChars = it }
        }
    }
}

private fun summary(label: String, t: Tally): String {
    if (t.calls == 0L) return "$label: no AI calls."
    val parts = buildList {
        add("${t.calls} calls")
        if (t.tokens > 0) add("${UsageMeter.count(t.tokens)} tokens" + if (t.cachedTokens > 0) " (${UsageMeter.count(t.cachedTokens)} cached)" else "")
        if (t.chars > 0) add("${UsageMeter.count(t.chars)} voice characters")
        add("≈ ${UsageMeter.money(t.usd)}")
    }
    return "$label: " + parts.joinToString(" · ")
}

@Composable
private fun Body(text: String) {
    BasicText(text, Modifier.padding(top = Space.s), style = TextStyle(fontFamily = Sans, color = LocalArc.current.textDim, fontSize = 13.sp))
}

@Composable
private fun Field(value: String, hint: String, type: KeyboardType = KeyboardType.Text, secret: Boolean = false, onChange: (String) -> Unit) {
    val c = LocalArc.current
    Box(
        Modifier.fillMaxWidth().border(1.dp, c.textDim.copy(alpha = .5f), Shapes.s)
            .padding(horizontal = Space.l, vertical = Space.m),
    ) {
        if (value.isEmpty()) HudText(hint, color = c.textDim, size = 14.sp)
        BasicTextField(
            value, onChange,
            singleLine = true,
            textStyle = TextStyle(color = c.text, fontSize = 15.sp, fontFamily = Mono),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false),
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
        )
    }
}
