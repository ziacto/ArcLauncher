package dev.arc.launcher.ui.muse

import dev.arc.launcher.ui.voice.WakeArmedDot
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Sans
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import dev.arc.launcher.ui.theme.ArcIcons
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.data.ai.Muse
import dev.arc.launcher.data.ai.MusePhase
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.liquidGlass
import dev.arc.launcher.ui.GlassLevel
import dev.arc.launcher.ui.BlurBehind
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.floatingSheetShape
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalSkin
import androidx.compose.runtime.CompositionLocalProvider
import dev.arc.launcher.ui.theme.Mono
import dev.arc.launcher.ui.theme.Space

/**
 * Hold-to-talk for any element (the Arc dial core, the floating orb): press starts listening and
 * calls [onOpen] so the overlay shows the face; release stops listening. Asks for the microphone on
 * first use; after granting, the user holds again.
 */
@Composable
fun Modifier.museHoldToTalk(muse: Muse, onOpen: () -> Unit, onTap: (() -> Unit)? = null): Modifier {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val open by rememberUpdatedState(onOpen)
    val tap by rememberUpdatedState(onTap)
    return this.pointerInput(muse) {
        detectTapGestures(
            onTap = { tap?.invoke() },
            onLongPress = { /* handled by onPress so listening starts without the long-press delay */ },
            onPress = {
                val started = withTimeoutOrNullCompat(220) { tryAwaitRelease() }
                if (started != null) return@detectTapGestures // a quick tap, not a hold
                open()
                if (!muse.hasMicPermission()) {
                    ask.launch(Manifest.permission.RECORD_AUDIO)
                    return@detectTapGestures
                }
                muse.startListening()
                tryAwaitRelease()
                muse.stopListening()
            },
        )
    }
}

/** Small helper so a hold is told apart from a tap without importing coroutine internals at call sites. */
private suspend fun <T> withTimeoutOrNullCompat(ms: Long, block: suspend () -> T): T? =
    kotlinx.coroutines.withTimeoutOrNull(ms) { block() }

/** Floating Muse orb for layouts without a dial (Bubble, Terminal, …): tap opens, hold talks. */
@Composable
fun MuseOrb(muse: Muse, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    // Only the phase: transcript and answer keystrokes shouldn't recompose every orb on the home screen.
    val phaseFlow = remember(muse) { muse.ui.map { it.phase }.distinctUntilChanged() }
    val phase by phaseFlow.collectAsStateWithLifecycle(muse.ui.value.phase)
    androidx.compose.foundation.layout.Box(modifier) {
        MuseFace(
            phase, { muse.level.floatValue },
            Modifier
                .semantics { contentDescription = "$MUSE_NAME assistant. Hold to talk" }
                .museHoldToTalk(muse, onOpen = onOpen, onTap = onOpen),
            size = 56.dp,
        )
        // Lit while the wake phrase is armed.
        WakeArmedDot(Modifier.align(androidx.compose.ui.Alignment.TopEnd))
    }
}

/** The Muse panel: face, transcript, streaming answer, confirm cards, text fallback and a mic button. */
@Composable
fun BoxScope.MuseOverlay(visible: Boolean, muse: Muse, onDismiss: () -> Unit, onOpenAiSettings: () -> Unit) {
    val c = LocalArc.current
    // The panel has its own speech buttons; the floating controls take over whenever it's closed.
    LaunchedEffect(visible) { dev.arc.launcher.data.voice.VoiceHooks.musePanelVisible.value = visible }
    AnimatedVisibility(visible, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f))
                .pointerInput(Unit) { detectTapGestures { muse.cancel(); onDismiss() } }
        )
    }
    AnimatedVisibility(
        visible,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically(Motion.emphasized()) { it } + fadeIn(Motion.fade()),
        exit = slideOutVertically(Motion.exit(200)) { it } + fadeOut(Motion.fade()),
    ) {
        val ui by muse.ui.collectAsStateWithLifecycle()
        val skin = currentSkin()
        val shape = skin.floatingSheetShape
        val glass = LocalGlass.current
        // Static panel over a static home: blur what's behind it on API 31+.
        BlurBehind(glass)
        var typed by rememberSaveable { mutableStateOf("") }
        Column(
            Modifier
                // Floats inside the safe area like every sheet, so all four corners are visible.
                .navigationBarsPadding()
                .imePadding()
                .padding(start = Space.s, end = Space.s, bottom = Space.s)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .then(
                    if (glass) Modifier.liquidGlass(shape, c, GlassLevel.Sheet)
                    else Modifier.background(c.bg.copy(alpha = .97f), shape).border(1.dp, c.accent.copy(alpha = .35f), shape)
                )
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(Space.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MuseFace(ui.phase, { muse.level.floatValue }, Modifier.museHoldToTalk(muse, onOpen = {}), size = 150.dp)
            PhaseIndicator(
                ui.phase,
                when (ui.phase) {
                    MusePhase.Listening -> "LISTENING…"
                    MusePhase.Thinking -> "THINKING…"
                    MusePhase.Speaking -> "SPEAKING"
                    MusePhase.Error -> "SOMETHING WENT WRONG"
                    MusePhase.Idle -> if (muse.isConfigured) "HOLD THE FACE TO TALK" else "HOLD THE FACE FOR INSTANT COMMANDS"
                },
                { muse.level.floatValue },
                Modifier.padding(top = Space.m),
            )
            // Media-style speech controls: always a way to pause, stop or hear it again, not just by voice.
            SpeechChips(ui.phase, ui.paused, ui.answer.isNotBlank(), Modifier.padding(top = Space.m)) { action ->
                when (action) {
                    SpeechAction.PAUSE -> muse.pauseTalking()
                    SpeechAction.RESUME -> muse.resumeTalking()
                    SpeechAction.STOP -> muse.stopTalking()
                    SpeechAction.REPLAY -> muse.replayAnswer()
                }
            }
            val scroll = rememberScrollState()
            // Keep the newest words in view as the transcript and reply grow.
            LaunchedEffect(ui.transcript.length, ui.answer.length) { scroll.animateScrollTo(scroll.maxValue) }
            Column(
                Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(scroll).padding(vertical = Space.m),
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                LiveTranscript(ui.transcript, listening = ui.phase == MusePhase.Listening)
                // An AI-only request with no AI connected: one consistent line with CONNECT, not a bare error.
                val noAi = dev.arc.launcher.ui.AiConnect.isNoAiError(ui.error) || dev.arc.launcher.ui.AiConnect.isNoAiError(ui.answer)
                if (noAi) {
                    dev.arc.launcher.ui.AiNeededNotice(dev.arc.launcher.ui.AiConnect.ANSWERS, onConnect = onOpenAiSettings)
                } else {
                    if (ui.answer.isNotBlank()) {
                        // AI-generated text is always marked as such, with a way to report it (Play AI-generated content).
                        if (muse.isConfigured) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            HudText("✦ AI", Modifier.weight(1f), color = c.accent, size = 11.sp, weight = androidx.compose.ui.text.font.FontWeight.Bold)
                            if (ui.phase != MusePhase.Thinking) {
                                ReportAnswerAction(ui.answer, dev.arc.launcher.data.ai.ReportSource.ANDY, question = ui.transcript)
                            }
                        }
                        SpokenAnswer(ui.answer, ui.phase, ui.spokenUpTo)
                    }
                    ui.error?.let { BasicText(it, style = TextStyle(fontFamily = Sans, color = c.danger, fontSize = 15.sp)) }
                }
            }
            ui.pending?.let { p ->
                Column(
                    Modifier.fillMaxWidth().border(1.dp, c.accent, Shapes.m).padding(Space.l),
                    verticalArrangement = Arrangement.spacedBy(Space.m),
                ) {
                    HudText("// CONFIRM", color = c.accent, size = 11.sp)
                    BasicText(p.description, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp))
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                        HudChip("✓ GO AHEAD") { muse.confirm(true) }
                        HudChip("✕ CANCEL", color = c.textDim) { muse.confirm(false) }
                    }
                }
            }
            if (!muse.isConfigured) {
                ConnectYourAi(onOpenAiSettings)
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(top = Space.s)
                        .border(1.dp, c.textDim.copy(alpha = .5f), Shapes.m)
                        .padding(horizontal = Space.l, vertical = Space.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (typed.isEmpty()) HudText("Or type to $MUSE_NAME…", color = c.textDim, size = 14.sp)
                        BasicTextField(
                            typed, { typed = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.text, fontSize = 15.sp, fontFamily = Mono),
                            cursorBrush = SolidColor(c.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { muse.ask(typed); typed = "" }),
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Type a message to $MUSE_NAME" },
                        )
                    }
                    Spacer(Modifier.size(Space.s))
                    val onAccent = currentSkin().onAccent
                    Box(
                        Modifier.size(Space.titleRow).background(c.accent, CircleShape)
                            .semantics { contentDescription = "Hold to talk" }
                            .museHoldToTalk(muse, onOpen = {}),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(rememberVectorPainter(ArcIcons.Mic), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(onAccent))
                    }
                }
            }
        }
    }
}

/** Andy's panel with no AI connected: what needs one, and the same two buttons as onboarding. */
@Composable
private fun ConnectYourAi(onOpenAiSettings: () -> Unit) {
    val c = LocalArc.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        HudText("✦ CONNECT YOUR AI", color = c.accent, size = 12.sp)
        BasicText(
            "$MUSE_NAME's answers, screen help, camera explain and phone tasks run on an AI service you choose and pay " +
                "for, or a free model on your own computer. Your key stays encrypted on this phone. Instant commands like " +
                "\"open WhatsApp\" or \"battery\" work without one: hold the face and say them.",
            style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 14.sp, lineHeight = 19.sp),
        )
        val consent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.AI_DATA)
        dev.arc.launcher.ui.ConnectAiButtons(
            onOpenCode = { consent.ask("OpenCode") { onOpenAiSettings(); beginOpenCodeConnect(ctx) } },
            onOther = onOpenAiSettings,
        )
    }
}

/**
 * The panel's speech buttons: the same actions, glyphs and chip shape as the floating [SpeechControls], in the
 * current skin's idiom (shape, type and casing), 48 dp tall. Shows nothing while there is nothing to control.
 */
@Composable
fun SpeechChips(phase: MusePhase, paused: Boolean, hasAnswer: Boolean, modifier: Modifier = Modifier, onAction: (SpeechAction) -> Unit) {
    val talking = phase == MusePhase.Speaking || phase == MusePhase.Thinking
    if (!talking && !paused && !hasAnswer) return
    val c = LocalArc.current
    val skin = currentSkin()
    // Shape and type from the skin; colours stay the panel's own.
    CompositionLocalProvider(LocalSkin provides skin) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            @Composable
            fun chip(action: SpeechAction, primary: Boolean) = HudChip(
                SpeechGlyphs.chip(skin.kind, action),
                Modifier.heightIn(min = 48.dp).semantics { contentDescription = SpeechGlyphs.description(action) },
                color = if (primary) c.accent else c.textDim,
            ) { onAction(action) }
            when {
                paused -> chip(SpeechAction.RESUME, primary = true)
                phase == MusePhase.Speaking -> chip(SpeechAction.PAUSE, primary = true)
            }
            if (talking || paused) chip(SpeechAction.STOP, primary = false)
            if (!talking && hasAnswer) chip(SpeechAction.REPLAY, primary = false)
        }
    }
}
