package dev.arc.launcher.ui.consent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.arc.launcher.data.ai.ConsentKind
import dev.arc.launcher.data.ai.ConsentStore
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.ui.GlassLevel
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.fx.LocalHapticsEnabled
import dev.arc.launcher.ui.glassSurface
import dev.arc.launcher.ui.overlay.PrivacyPolicyPage
import dev.arc.launcher.ui.theme.ArcIcons
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.floatingSheetShape

// ------------------------------------------------------------------------------------------------ sheet shell

/**
 * A floating glass sheet in a dialog window, bottom-aligned like the Andy panel: the shared shell for the consent
 * disclosures and the report sheet. Tapping outside dismisses.
 */
@Composable
fun ArcSheetDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().clickable(indication = null, interactionSource = null, onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            ArcSheet(Modifier.clickable(indication = null, interactionSource = null) {}, content)
        }
    }
}

/** The sheet itself (also rendered directly by the screenshot tests): skin, glass, safe-area margins, scrolls when tall. */
@Composable
fun ArcSheet(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val skin = currentSkin()
    SkinScope(skin) {
        Column(
            modifier
                .navigationBarsPadding()
                .imePadding()
                .padding(start = Space.s, end = Space.s, bottom = Space.s)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .glassSurface(skin.floatingSheetShape, GlassLevel.Sheet)
                .verticalScroll(rememberScrollState())
                .padding(Space.sheet),
            content = content,
        )
    }
}

/** Sheet header: the subject's glyph in a soft accent disc, then the question in the title voice. */
@Composable
fun SheetHeader(icon: ImageVector, title: String, kicker: String? = null) {
    val c = LocalArc.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(44.dp).background(c.accent.copy(alpha = .14f), CircleShape).border(1.dp, c.accent.copy(alpha = .45f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(rememberVectorPainter(icon), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(c.accent))
        }
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            if (kicker != null) HudText(kicker, color = c.accent, size = 10.sp, spacing = 1.6.sp)
            BasicText(
                title,
                Modifier.padding(top = if (kicker != null) 2.dp else 0.dp).semantics { heading() },
                style = TextStyle(fontFamily = currentSkin().font, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Medium, lineHeight = 25.sp),
            )
        }
    }
}

/** A paragraph in a sheet. */
@Composable
fun SheetBody(text: String, modifier: Modifier = Modifier, dim: Boolean = false) {
    val c = LocalArc.current
    BasicText(
        text,
        modifier.padding(top = Space.m),
        style = TextStyle(fontFamily = Sans, color = if (dim) c.textDim else c.text, fontSize = 14.sp, lineHeight = 20.sp),
    )
}

/** One point of a disclosure: an accent glyph, a short title and what it means. */
@Composable
fun SheetPoint(icon: ImageVector, title: String, text: String) {
    val c = LocalArc.current
    Row(Modifier.fillMaxWidth().padding(top = Space.m).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Image(rememberVectorPainter(icon), null, Modifier.padding(top = 2.dp).size(18.dp), colorFilter = ColorFilter.tint(c.accent))
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            HudText(title, color = c.text, size = 12.sp, weight = FontWeight.Bold, maxLines = 2)
            BasicText(text, Modifier.padding(top = 2.dp), style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp, lineHeight = 18.sp))
        }
    }
}

/** The decline / agree pair: a quiet chip and the one solid accent action, which takes the rest of the row. */
@Composable
fun SheetActions(decline: String, agree: String, onDecline: () -> Unit, onAgree: () -> Unit) {
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    val c = LocalArc.current
    Row(
        Modifier.fillMaxWidth().padding(top = Space.xl),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HudChip(decline, color = c.textDim, onClick = onDecline)
        HudChip(agree, Modifier.weight(1f).heightIn(min = 52.dp), primary = true) {
            Haptics.confirm(view, haptics)
            onAgree()
        }
    }
}

// ------------------------------------------------------------------------------------------------ consent gate

/**
 * Runs a sensitive step behind its disclosure: [ask] runs it at once when the user already agreed to this version
 * of the disclosure ([ConsentKind.remembered]), otherwise it shows the disclosure and runs it only on Agree.
 */
@Stable
class ConsentGate internal constructor(val kind: ConsentKind, private val store: ConsentStore) {
    internal class Pending(val to: String?, val then: () -> Unit, val onDecline: () -> Unit = {})

    internal var pending by mutableStateOf<Pending?>(null)

    /**
     * [to] names who receives the data (the AI provider), where the disclosure has one. [onDecline] runs when the user
     * declines or dismisses the disclosure.
     */
    fun ask(to: String? = null, onDecline: () -> Unit = {}, then: () -> Unit) {
        if (store.isAccepted(kind)) then() else pending = Pending(to, then, onDecline)
    }

    internal fun agree() {
        val p = pending ?: return
        store.accept(kind)
        pending = null
        p.then()
    }

    internal fun decline() {
        val p = pending ?: return
        pending = null
        p.onDecline()
    }
}

/** A [ConsentGate] for [kind] whose disclosure dialog is shown from here when needed. */
@Composable
fun rememberConsentGate(kind: ConsentKind): ConsentGate {
    val ctx = LocalContext.current
    val gate = remember(kind) { ConsentGate(kind, ConsentStore(ctx)) }
    gate.pending?.let { p -> ConsentDialog(kind, p.to, onAgree = gate::agree, onDecline = gate::decline) }
    return gate
}

/** The disclosure for [kind] in a sheet dialog. The privacy link opens the policy inside the same dialog. */
@Composable
fun ConsentDialog(kind: ConsentKind, to: String?, onAgree: () -> Unit, onDecline: () -> Unit) {
    var reading by remember { mutableStateOf(false) }
    if (reading) {
        Dialog(onDismissRequest = { reading = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            BackHandler { reading = false }
            PrivacyPolicyPage(onClose = { reading = false })
        }
        return
    }
    ArcSheetDialog(onDismiss = onDecline) {
        ConsentContent(kind, to, onAgree = onAgree, onDecline = onDecline, onPrivacy = { reading = true })
    }
}

/** The words of each disclosure. Kept plain and exact: what is read, what is done with it, where it goes. */
@Composable
fun ConsentContent(kind: ConsentKind, to: String?, onAgree: () -> Unit, onDecline: () -> Unit, onPrivacy: () -> Unit) {
    when (kind) {
        ConsentKind.ACCESSIBILITY -> AccessibilityDisclosure(onAgree, onDecline)
        ConsentKind.AI_DATA -> AiDataDisclosure(to, onAgree, onDecline, onPrivacy)
        ConsentKind.NOTIFICATION_ACCESS -> {
            SheetHeader(ArcIcons.Campaign, "Show notification badges?", kicker = "NOTIFICATION ACCESS")
            SheetBody(
                "AI Andy reads your notifications to show unread badges on icons, your notification feed and what's playing. " +
                    "They stay on this phone.",
            )
            SheetBody(
                "They are sent to your AI only if you turn off \"Never send notification text\" in AI & $MUSE_NAME, and then " +
                    "only when you ask \"what did I miss\". On the next screen, turn on AI Andy.",
                dim = true,
            )
            SheetActions("NOT NOW", "CONTINUE ›", onDecline, onAgree)
        }
        ConsentKind.CALENDAR -> {
            SheetHeader(ArcIcons.Hourglass, "Show your calendar here?", kicker = "CALENDAR ACCESS")
            SheetBody("AI Andy reads today's and tomorrow's events to show your next meeting on the home screen. They stay on this phone.")
            SheetBody(
                "When you ask $MUSE_NAME about your schedule, it sends the titles and times of your next 24 hours of events to " +
                    "the AI you connected, to answer you.",
                dim = true,
            )
            SheetActions("NOT NOW", "ALLOW ›", onDecline, onAgree)
        }
        ConsentKind.CONTACTS -> {
            SheetHeader(ArcIcons.Contacts, "Show your contacts?", kicker = "CONTACTS")
            SheetBody("Show your contacts on the arc: one tap opens the dialer with their number. Contacts stay on this phone.")
            SheetActions("NOT NOW", "ALLOW ›", onDecline, onAgree)
        }
        ConsentKind.CALL_PHONE -> {
            SheetHeader(Icons.Filled.Call, "Call directly from the arc?", kicker = "PHONE CALLS")
            SheetBody("AI Andy will start the call as soon as you tap a contact or say \"call\" and a name. Off, the dialer opens with the number filled in and you press call.")
            SheetActions("NOT NOW", "ALLOW ›", onDecline, onAgree)
        }
    }
}

/**
 * The accessibility prominent disclosure (Play: shown in normal use before the service is enabled, affirmative
 * consent, and not combined with other data disclosures).
 */
@Composable
private fun AccessibilityDisclosure(onAgree: () -> Unit, onDecline: () -> Unit) {
    SheetHeader(ArcIcons.AccessibilityPerson, "Allow AI Andy's accessibility service?", kicker = "ACCESSIBILITY")
    SheetBody("AI Andy uses Android's accessibility service for these things only:")
    SheetPoint(
        ArcIcons.TouchApp, "Screen help when you ask",
        "Only when you ask, $MUSE_NAME reads the text and buttons on the screen in front of you to explain it, or to guide you " +
            "through a task: it points at the next button, says what to do and waits for you. You do the tapping; $MUSE_NAME " +
            "never taps, types or scrolls for you.",
    )
    SheetPoint(ArcIcons.Bolt, "Double-tap to lock", "Turns the screen off when you double-tap empty space on the home screen.")
    SheetPoint(ArcIcons.Mic, "Voice mouse", "After you say \"mouse on\", it moves a pointer and clicks only when you say \"click\". One command, one click.")
    SheetBody(
        "It does not collect anything in the background, never reads password fields or apps on your never-touch list, and " +
            "leaves permission, install and accessibility screens for you to tap. Turn it off any time in Settings › Accessibility.",
        dim = true,
    )
    SheetActions("NO THANKS", "AGREE & OPEN SETTINGS", onDecline, onAgree)
}

/** First AI connection: what is sent, to whom and when (Play User Data: applies to third-party AI too). */
@Composable
private fun AiDataDisclosure(to: String?, onAgree: () -> Unit, onDecline: () -> Unit, onPrivacy: () -> Unit) {
    val c = LocalArc.current
    val who = to?.takeIf { it.isNotBlank() } ?: "the AI provider you choose"
    SheetHeader(ArcIcons.Upload, "Send your requests to $who?", kicker = "YOUR AI, YOUR KEY")
    SheetBody("To answer you, AI Andy sends what you type or say (as text) to $who, using your own key. Depending on what you turn on, it can also send:")
    SheetPoint(
        ArcIcons.TouchApp, "Screen text",
        "While $MUSE_NAME Agent is on, the text on your screen with each request; a screenshot only when screenshot fallback " +
            "is on, and never on screens with codes or passwords.",
    )
    SheetPoint(ArcIcons.Target, "Photos and articles", "Photos you ask the camera about, and articles you ask it to summarise.")
    SheetPoint(ArcIcons.Hourglass, "Calendar and notifications", "Only when you ask. Notification text stays off until you allow it.")
    SheetBody(
        "The provider's own privacy policy covers what it receives. AI Andy has no server and keeps no copy; your key is " +
            "encrypted on this phone and never backed up. No ads, no analytics.",
        dim = true,
    )
    HudText(
        "READ THE PRIVACY POLICY",
        Modifier.padding(top = Space.m).heightIn(min = Space.titleRow).clickable(role = Role.Button, onClick = onPrivacy).padding(vertical = Space.m),
        color = c.accent, size = 11.sp, spacing = 1.2.sp,
    )
    SheetActions("CANCEL", "I AGREE", onDecline, onAgree)
}
