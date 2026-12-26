@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.agent

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import dev.arc.launcher.data.ai.MUSE_NAME
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.BuildFlags
import dev.arc.launcher.LockService
import dev.arc.launcher.data.agent.AgentSettings
import dev.arc.launcher.data.agent.SafetyPolicy
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.ToggleRow
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Mono
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Space

/**
 * Andy's screen help in AI & Andy settings. The simple part ([advanced] false): the opt-in, what it does and the
 * accessibility step. The advanced part: the screenshot fallback and the never-touch list.
 *
 * With [BuildFlags.AUTONOMOUS_AGENT] off (the Play build) this is guide mode only: Andy reads the screen, points at
 * the next step and waits for the user's tap; it never taps, types or scrolls in other apps.
 */
@Composable
fun AgentSection(advanced: Boolean = false) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val s = remember { AgentSettings.get(ctx) }
    val enabled by s.enabled.collectAsStateWithLifecycle()
    val alwaysConfirm by s.alwaysConfirm.collectAsStateWithLifecycle()
    val vision by s.vision.collectAsStateWithLifecycle()
    val guide by s.guide.collectAsStateWithLifecycle()
    val blocklist by s.blocklist.collectAsStateWithLifecycle()
    var explaining by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val serviceOn = remember(enabled, explaining) { LockService.isEnabled(ctx) }
    val autonomous = BuildFlags.AUTONOMOUS_AGENT
    // Every jump to Accessibility settings goes through the dedicated accessibility disclosure (its own step,
    // separate from the AI data card).
    val accessibility = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.ACCESSIBILITY)
    val openAccessibility = {
        accessibility.ask { runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    if (advanced) {
        SectionLabel("SCREEN HELP")
        ToggleRow("Screenshot fallback", "Send a screenshot when the screen has few readable elements (image-capable models only)", vision) { s.setVision(it) }
        if (autonomous) {
            ToggleRow("Guide mode", "Point at each step and let you tap, instead of acting (say \"show me how…\")", guide) { s.setGuide(it) }
            ToggleRow("Always confirm", "Ask before every action, not just risky ones", alwaysConfirm) { s.setAlwaysConfirm(it) }
        }
        SectionLabel("NEVER-TOUCH LIST [${blocklist.size}]")
        Note("Apps $MUSE_NAME will never read or help with. \"*word\" matches any app whose package contains the word.")
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            blocklist.sorted().forEach { rule ->
                HudChip("$rule  ✕", selected = false) { s.setBlocklist(blocklist - rule) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).border(1.dp, c.textDim.copy(alpha = .5f), Shapes.s).padding(horizontal = Space.m, vertical = Space.m)) {
                if (draft.isEmpty()) HudText("com.example.app or *keyword", color = c.textDim, size = 13.sp)
                BasicTextField(draft, { draft = it }, singleLine = true, textStyle = TextStyle(color = c.text, fontFamily = Mono, fontSize = 14.sp), cursorBrush = SolidColor(c.accent))
            }
            HudText(
                "ADD",
                Modifier.heightIn(min = Space.titleRow).clickable { if (draft.isNotBlank()) { s.setBlocklist(blocklist + draft.trim()); draft = "" } }
                    .padding(horizontal = Space.l, vertical = Space.m),
                color = c.accent, size = 12.sp,
            )
        }
        HudText(
            "RESET TO DEFAULTS",
            Modifier.heightIn(min = Space.titleRow).clickable { s.setBlocklist(SafetyPolicy.DEFAULT_BLOCKLIST) }.padding(vertical = Space.m),
            color = c.textDim, size = 11.sp,
        )
        return
    }

    val title = if (autonomous) "$MUSE_NAME Agent" else "Screen help"
    val off = if (autonomous) "Control apps by voice or text" else "$MUSE_NAME shows you where to tap and waits for you"
    ToggleRow(title, if (enabled && !serviceOn) "On, but $MUSE_NAME's accessibility service is off" else off, enabled) { on ->
        if (on) explaining = true else s.setEnabled(false)
    }

    if (explaining) {
        Column(
            Modifier.fillMaxWidth().padding(top = Space.s).border(1.dp, c.accent.copy(alpha = .6f), Shapes.m).padding(Space.l),
        ) {
            HudText("BEFORE YOU TURN IT ON", color = c.accent, size = 12.sp)
            Note(if (autonomous) AUTONOMOUS_EXPLAINER else GUIDE_EXPLAINER)
            Row(Modifier.padding(top = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip("TURN ON", primary = true) {
                    s.setEnabled(true)
                    explaining = false
                    if (!LockService.isEnabled(ctx)) openAccessibility()
                }
                HudChip("NOT NOW", selected = false) { explaining = false }
            }
        }
    }

    if (enabled && !serviceOn) {
        HudChip("ENABLE AI ANDY IN ACCESSIBILITY", Modifier.fillMaxWidth().padding(top = Space.s), icon = Icons.Filled.Settings) {
            openAccessibility()
        }
    }
}

/** What guide mode reads and does, before the user turns it on (the Play build). */
private val GUIDE_EXPLAINER =
    "• What it does: when you ask \"show me how…\" or \"what is this?\", $MUSE_NAME reads the screen you're on, points at " +
        "the next step, says what to do and waits for you to tap. It never taps, types or scrolls for you.\n" +
        "• What it sees: only while you're getting help, the text and buttons on the current screen (never password fields " +
        "or protected apps), sent to the AI provider you chose; a screenshot only if the text isn't enough and your model reads images.\n" +
        "• What it never helps with: banking, payment, password and authenticator apps, security settings and password fields.\n" +
        "• Stop it: the STOP button, saying \"stop\", or pressing Back twice quickly.\n" +
        "• It needs AI Andy's accessibility service (the same one used for double-tap lock)."

/** The autonomous agent's explainer (non-Play builds only). */
private val AUTONOMOUS_EXPLAINER =
    "• What it sees: while it's on, every request to $MUSE_NAME includes the text and buttons on the current screen " +
        "(never password fields or protected apps), sent to the AI provider you chose. During a task it also reads the " +
        "screen of the app it's working in and, only if the element list isn't enough and your model supports images, a screenshot.\n" +
        "• What it does: taps, types, scrolls and opens apps, with a pointer showing each step.\n" +
        "• What it asks first: sending, posting, paying, deleting, calling or changing settings.\n" +
        "• What it leaves to you: permission prompts, app installs and accessibility settings. You tap those yourself.\n" +
        "• What it never touches: banking, payment, password and authenticator apps, security settings and password fields.\n" +
        "• Stop it: the STOP button, saying \"stop\", or pressing Back twice quickly.\n" +
        "• It needs ARC's accessibility service (the same one used for double-tap lock)."

@Composable
private fun Note(text: String) {
    BasicText(text, Modifier.padding(top = Space.s), style = TextStyle(fontFamily = Sans, color = LocalArc.current.textDim, fontSize = 13.sp))
}
