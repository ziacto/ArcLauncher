package dev.arc.launcher.ui.overlay

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.ai.AnswerReports
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.data.ai.SUPPORT_EMAIL
import dev.arc.launcher.ui.GlassLevel
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.HudToast
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.glassSurface
import dev.arc.launcher.ui.theme.ArcIcons
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.pageEdgeFade
import dev.arc.launcher.ui.theme.skinScreen
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The full privacy policy online (Play listing and in-app link).
 *
 * TODO(owner): publish the policy at this address (or change it) before release; the in-app text below must match it.
 */
const val PRIVACY_POLICY_URL = "https://aiandy.app/privacy"

/** When the in-app policy text last changed. */
const val PRIVACY_POLICY_UPDATED = "25 December 2026"

/** Opens the in-app Privacy page from anywhere (onboarding, settings, disclosures); [PrivacyPolicyHost] shows it. */
object PrivacyNav {
    val open = MutableStateFlow(false)
    fun show() { open.value = true }
    fun close() { open.value = false }
}

/** Shows the in-app privacy policy above every panel (mounted once in ArcApp). */
fun showPrivacyPolicy() = PrivacyNav.show()

@Composable
fun PrivacyPolicyHost() {
    val open by PrivacyNav.open.collectAsState()
    val skin = currentSkin()
    AnimatedVisibility(open, enter = skin.enter(), exit = skin.exit()) {
        SkinScope(skin) {
            BackHandler(onBack = PrivacyNav::close)
            PrivacyPolicyPage(onClose = PrivacyNav::close)
        }
    }
}

/** The full-screen Privacy page: pinned title, scrolling plain-language policy. */
@Composable
fun PrivacyPolicyPage(onClose: () -> Unit) {
    val skin = currentSkin()
    SkinScope(skin) {
        Box(Modifier.fillMaxSize().skinScreen(skin).pointerInput(Unit) { detectTapGestures { } }, contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Box(Modifier.padding(start = Space.gutter, end = Space.gutter, top = Space.screenTop)) {
                    SkinTitle("Privacy", onClick = onClose)
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().pageEdgeFade().verticalScroll(rememberScrollState())
                        .padding(start = Space.gutter, end = Space.gutter, bottom = Space.xl),
                ) { PrivacyPolicyBody() }
            }
        }
    }
}

/** The policy itself. Keep it accurate to the code: every line here is a promise. */
@Composable
fun PrivacyPolicyBody() {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val skin = currentSkin()

    // The short version, as a glass card.
    Column(
        Modifier.padding(top = Space.m).fillMaxWidth().glassSurface(skin.cardShape, GlassLevel.Card).padding(Space.sheet),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).background(c.accent.copy(alpha = .14f), CircleShape).border(1.dp, c.accent.copy(alpha = .45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Image(rememberVectorPainter(ArcIcons.PrivacyShield), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(c.accent)) }
            Spacer(Modifier.width(Space.m))
            Column(Modifier.weight(1f)) {
                HudText("THE SHORT VERSION", color = c.accent, size = 10.sp, spacing = 1.6.sp)
                BasicText(
                    "Your phone, your AI, your data.",
                    Modifier.padding(top = 2.dp),
                    style = TextStyle(fontFamily = skin.font, color = c.text, fontSize = 19.sp, fontWeight = FontWeight.Medium),
                )
            }
        }
        Spacer(Modifier.height(Space.s))
        listOf(
            "No ads, no analytics, no tracking, no account.",
            "Nothing goes to an AI until you connect one, and then only to the provider you chose.",
            "Your AI key is encrypted on this phone and never backed up.",
            "AI Andy has no server of its own and never sells or shares your data.",
        ).forEach { Check(it) }
    }

    SectionLabel("ON THIS PHONE")
    Para(
        "The launcher, app search, layouts, themes, widgets, instant voice commands, the voice mouse, emergency mode, the " +
            "offline library, your contacts on the arc and the facts $MUSE_NAME remembers all work and stay on this phone. The wake word is detected on " +
            "this phone: no audio is sent while it listens.",
    )

    SectionLabel("SENT TO YOUR AI PROVIDER")
    Para(
        "Only after you connect an AI provider you choose (OpenCode, OpenAI, Anthropic, Google, OpenRouter, or a model on your " +
            "own computer), and only when you use an AI feature:",
    )
    Bullet("What you type or say to $MUSE_NAME, as text, with the current time and the facts you asked it to remember.")
    Bullet("While $MUSE_NAME Agent is on: the text and buttons on the current screen, with each request.")
    Bullet(
        "Screenshots: only when screenshot fallback is on and the screen has too little readable text, and never on screens " +
            "showing one-time codes or passwords, password fields, or apps on your never-touch list.",
    )
    Bullet("Photos you ask the camera about, and articles or headlines you ask it to summarise.")
    Bullet("Your next calendar events, or your notifications, only when you ask; notification text stays off until you allow it.")
    Para("The provider's own privacy policy covers what it receives. AI Andy keeps no copy anywhere else.", dim = true)

    SectionLabel("SPEECH")
    Para(
        "After the wake phrase, your words are turned into text by your phone's speech recogniser. On many phones that runs on " +
            "the device; otherwise your phone's speech service (often Google's) may process the audio online. Only the " +
            "recognised text goes to your AI.",
    )

    SectionLabel("ACCESSIBILITY SERVICE")
    Para(
        "Used only for tasks you ask $MUSE_NAME to do, double-tap to lock and the voice mouse. It collects nothing in the " +
            "background and leaves permission, install and accessibility screens for you to tap. AI Andy asks before you turn it on.",
    )

    SectionLabel("CONTACTS AND CALLS")
    Para(
        "Only after you allow it, AI Andy reads your contacts (names, favourites, photos and numbers) on this phone to show " +
            "them on the arc and to call by name. They are never sent to your AI provider or anywhere else, and AI Andy keeps " +
            "no copy, only the last number you used for each contact. A tap opens the dialer with the number filled in and " +
            "you press call. Only if you turn on \"Call directly from the arc\" does AI Andy ask for the phone permission " +
            "and start the call itself. Messages are drafts you send yourself.",
    )

    SectionLabel("LOCATION")
    Para(
        "Used only when you tap for Nearby help, local news or weather, or Emergency, once per tap, never in the background. " +
            "Nearby, news and weather ask for approximate location only; precise location is asked only for Emergency's " +
            "\"share my location\". Rounded coordinates go to the map, weather and prayer-time services that answer.",
    )

    SectionLabel("OTHER SERVICES")
    Para(
        "The Learn hub, markets and nearby fetch public information (Wikipedia, news, prices, weather) from those services " +
            "directly, without your name or account. \"More markets\" uses an unofficial source and stays off unless you turn it on.",
    )

    SectionLabel("YOUR KEYS")
    Para("API keys are encrypted with this phone's Android Keystore, never backed up, and sent only to the provider they belong to.")

    SectionLabel("DELETE YOUR DATA")
    Para(
        "In AI & $MUSE_NAME: Remove a key, Wipe memory and Reset counts. Turning off $MUSE_NAME Agent or the accessibility " +
            "service stops all screen reading. Uninstalling AI Andy, or Settings › Apps › AI Andy › Clear storage, deletes " +
            "everything it stored.",
    )
    val reports = remember { AnswerReports.get(ctx) }
    var reportCount by remember { mutableIntStateOf(reports.all().size) }
    if (reportCount > 0) {
        Para("$reportCount reported answer${if (reportCount == 1) "" else "s"} saved on this phone.", dim = true)
        HudChip("CLEAR MY REPORTS", Modifier.padding(top = Space.s), color = c.danger) {
            reports.clear()
            reportCount = 0
            HudToast.show(ctx, "Reports cleared")
        }
    }

    SectionLabel("CONTACT")
    Para("Questions or requests: $SUPPORT_EMAIL", dim = true)
    Para("Last updated $PRIVACY_POLICY_UPDATED.", dim = true)

    Column(Modifier.padding(top = Space.xl).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        HudChip("FULL POLICY ONLINE", Modifier.fillMaxWidth(), icon = ArcIcons.OpenExternal) {
            runCatching {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { HudToast.show(ctx, "No browser found. The policy is at $PRIVACY_POLICY_URL") }
        }
    }
}

@Composable
private fun Para(text: String, dim: Boolean = false) {
    val c = LocalArc.current
    BasicText(
        text,
        Modifier.padding(top = Space.xs),
        style = TextStyle(fontFamily = Sans, color = if (dim) c.textDim else c.text, fontSize = 14.sp, lineHeight = 21.sp),
    )
}

@Composable
private fun Bullet(text: String) {
    val c = LocalArc.current
    Row(Modifier.padding(top = Space.s).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 8.dp, end = Space.m).size(5.dp).background(c.accent, CircleShape))
        BasicText(text, Modifier.weight(1f), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, lineHeight = 21.sp))
    }
}

@Composable
private fun Check(text: String) {
    val c = LocalArc.current
    Row(Modifier.padding(top = Space.s).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        HudText("✓", Modifier.width(24.dp), color = c.accent, size = 14.sp, weight = FontWeight.Bold)
        BasicText(text, Modifier.weight(1f), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, lineHeight = 20.sp))
    }
}
