@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.overlay

import dev.arc.launcher.ui.theme.pageEdgeFade
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Type
import dev.arc.launcher.ui.theme.skinScreen
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.SkinTitle
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.ConnectAiButtons
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.data.NotificationHub
import androidx.compose.ui.platform.LocalContext
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.liquidGlass
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.ArcIcons
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalGlass

/** A home layout as offered to the user: name, one-line pitch and a glyph. */
/** [id] is what Prefs stores, so removing a layout never renumbers the others. */
/**
 * [primary] layouts are offered up front; the rest sit under MORE LAYOUTS (EXPERIMENTAL) but stay fully
 * supported, and anyone already on one keeps it. [aliases] are older names voice and agents still accept.
 */
data class LayoutOption(
    val id: Int,
    val name: String,
    val pitch: String,
    val glyph: String,
    val primary: Boolean = false,
    val aliases: List<String> = emptyList(),
) {
    fun matches(query: String) = query.isNotBlank() &&
        (listOf(name) + aliases).any { it.contains(query.trim(), ignoreCase = true) }
}

val LayoutOptions = listOf(
    LayoutOption(0, "ARC + RAIL", "Thumb arc of apps, A–Z scrubber, radial dial. Fast one-handed, and yours to tune.", "◐", primary = true, aliases = listOf("ARC")),
    // Dot Matrix under its user-facing name; id 7 is unchanged so saved prefs still resolve.
    LayoutOption(7, "SIMPLE", "Minimal black: dot clock, to-do, focus timer, habits, meetings.", "⁘", primary = true, aliases = listOf("DOT MATRIX")),
    LayoutOption(1, "BUBBLE CLOUD", "Pan a honeycomb of apps that swell under your eye.", "⬡"),
    LayoutOption(4, "TERMINAL", "Cyberpunk command line. Type a few letters, hit enter.", "›_"),
    LayoutOption(5, "ORBIT", "Twelve apps orbit an analog clock, with gauges and a curved dock.", "◎"),
    LayoutOption(6, "RETRO DECK", "Calm pixel 'dumb phone': agenda, habits, steps, pixel icons.", "▦"),
)

/** Label of the row that folds away the non-primary layouts. */
const val MORE_LAYOUTS = "MORE LAYOUTS (EXPERIMENTAL)"

/** Layout for a spoken / typed name, matching current names first, then old ones. */
fun findLayout(name: String): LayoutOption? =
    LayoutOptions.firstOrNull { it.name.contains(name.trim(), ignoreCase = true) && name.isNotBlank() }
        ?: LayoutOptions.firstOrNull { it.matches(name) }

/** A tip's leading mark: a vector, or a text glyph where the glyph itself is the point (the rail's "A"). */
private class Tip(val icon: ImageVector?, val glyph: String, val text: String)

private val Tips = listOf(
    Tip(ArcIcons.ArrowUp, "", "Swipe up (or tap ⌕) to search every app. Enter launches the best match."),
    Tip(ArcIcons.TouchApp, "", "Long-press any app to pin it, reorder, hide or uninstall."),
    Tip(null, "A", "On ARC + RAIL, slide your thumb down the A–Z rail to jump to a letter."),
    Tip(ArcIcons.Eject, "", "Tap STOCK (top-right) any time to go back to your phone's launcher."),
    Tip(Icons.Outlined.Notifications, "", "Badges show unread notifications; tap ◈ (top-right) for your feed."),
    Tip(ArcIcons.Widgets, "", "Add widgets: now playing, calendar, system, clocks, notes, or any Android widget."),
    Tip(Icons.Outlined.Settings, "", "Change layout, theme, glass, density and motion in Settings."),
)

/** First-run flow: pick a layout, pick a theme, learn the five gestures that matter. */
@Composable
fun Onboarding(
    visible: Boolean,
    layout: Int,
    accent: Int,
    isDefaultHome: Boolean,
    onLayout: (Int) -> Unit,
    onAccent: (Int) -> Unit,
    iconStyle: Int,
    onIconStyle: (Int) -> Unit,
    onGrantNotifications: () -> Unit,
    onMakeDefault: () -> Unit,
    onDone: () -> Unit,
    /** "Connect OpenCode" on the AI step; null = finish setup, open AI & ANDY and start the OpenCode flow. */
    onConnectOpenCode: (() -> Unit)? = null,
    /** "Use another provider" on the AI step; null = finish setup and open AI & ANDY settings. */
    onOtherProvider: (() -> Unit)? = null,
) {
    val connectOpenCode = dev.arc.launcher.ui.rememberConnectOpenCode()
    val connectOther = dev.arc.launcher.ui.rememberConnectAi()
    val aiConsent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.AI_DATA)
    val skin = currentSkin()
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
        SkinScope(skin) {
        val c = LocalArc.current
        val glass = LocalGlass.current
        var step by rememberSaveable { mutableIntStateOf(0) }
        Column(
            Modifier
                .fillMaxSize()
                .skinScreen(skin)
                .pointerInput(Unit) { detectTapGestures { } }
                .readableWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = Space.gutter),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = Space.titleRow).padding(top = Space.screenTop, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                SkinTitle("Setup")
                Spacer(Modifier.weight(1f))
                HudText("${step + 1}/$STEPS", color = c.textDim)
                Spacer(Modifier.width(Space.s))
                // 48dp target; the label sits where the old 6dp-padded text did.
                Box(
                    Modifier.heightIn(min = Space.titleRow).clickable(role = Role.Button, onClick = onDone).padding(horizontal = Space.s),
                    contentAlignment = Alignment.Center,
                ) { HudText("SKIP", color = c.textDim) }
            }
            // Progress segments
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(STEPS) { i ->
                    Box(Modifier.weight(1f).height(3.dp).background(if (i <= step) c.accent else c.accent.copy(alpha = .15f)))
                }
            }

            AnimatedContent(
                step,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    (slideInHorizontally(Motion.emphasized()) { it / 4 } + fadeIn(Motion.fade())) togetherWith
                        (slideOutHorizontally(Motion.exit()) { -it / 4 } + fadeOut(Motion.fade()))
                },
                label = "step",
            ) { s ->
                Column(Modifier.fillMaxSize().pageEdgeFade().verticalScroll(rememberScrollState()).padding(top = 24.dp)) {
                    when (s) {
                        0 -> {
                            Title("Choose your interface")
                            // Two primary layouts; the experimental ones fold away (open already if one is picked).
                            var more by rememberSaveable { mutableStateOf(LayoutOptions.any { !it.primary && it.id == layout }) }
                            val card: @Composable (LayoutOption) -> Unit = { opt ->
                                val i = opt.id
                                val on = i == layout
                                val shape = Shapes.m
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp)
                                        .then(if (glass) Modifier.liquidGlass(shape, c, selected = on) else Modifier.background(c.surface, shape))
                                        .border(if (on) 1.5.dp else 0.dp, if (on) c.accent else c.accent.copy(alpha = 0f), shape)
                                        .selectable(selected = on, role = Role.RadioButton) { onLayout(i) }
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    HudText(opt.glyph, Modifier.width(40.dp), color = c.accent, size = 22.sp, weight = FontWeight.Bold)
                                    Column(Modifier.weight(1f)) {
                                        HudText(opt.name, color = if (on) c.accent else c.text, size = 14.sp)
                                        BasicText(opt.pitch, Modifier.padding(top = 4.dp), style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp))
                                    }
                                    if (on) HudText("●", color = c.accent)
                                }
                            }
                            LayoutOptions.filter { it.primary }.forEach { card(it) }
                            MoreLayoutsToggle(more) { more = !more }
                            AnimatedVisibility(more, enter = expandVertically(Motion.emphasized()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.fade())) {
                                Column(Modifier.padding(top = Space.s)) { LayoutOptions.filter { !it.primary }.forEach { card(it) } }
                            }
                        }
                        1 -> {
                            Title("Pick a theme")
                            ThemeSwatches(accent, Accents.indices.filter { Accents[it].occasion == null }, onAccent)
                            SectionLabel("OCCASIONS")
                            OccasionSwatches(accent, onAccent)
                            SectionLabel("ICON STYLE")
                            IconStyleChips(iconStyle, onIconStyle)
                            BasicText(
                                "Themes apply instantly. Look behind this panel.",
                                Modifier.padding(top = 18.dp),
                                style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp),
                            )
                        }
                        2 -> {
                            Title("Six things to know")
                            Tips.forEach { tip ->
                                Row(Modifier.padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TipMark(tip.icon, tip.glyph)
                                    BasicText(tip.text, Modifier.weight(1f), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp))
                                }
                            }
                            val ctx = LocalContext.current
                            if (!NotificationHub.isAccessGranted(ctx)) {
                                Spacer(Modifier.height(10.dp))
                                HudChip("◈ SHOW NOTIFICATION BADGES", Modifier.fillMaxWidth(), color = c.text, onClick = onGrantNotifications)
                            }
                            if (!isDefaultHome) {
                                Spacer(Modifier.height(10.dp))
                                HudChip("◆ SET AI ANDY AS DEFAULT LAUNCHER", Modifier.fillMaxWidth(), onClick = onMakeDefault)
                            }
                        }
                        else -> AiStep(
                            // First AI connection: what is sent and to whom, before anything leaves the phone.
                            onOpenCode = { aiConsent.ask("OpenCode") { onDone(); (onConnectOpenCode ?: connectOpenCode)() } },
                            onOther = { onDone(); (onOtherProvider ?: connectOther)() },
                            onSkip = onDone,
                        )
                    }
                }
            }

            // BACK is a quiet text button on the left; NEXT is the one filled chip and takes the rest of the row.
            // Bottom padding keeps the row clear of the skin's corner bracket.
            Row(
                Modifier.fillMaxWidth().heightIn(min = Space.titleRow).padding(top = Space.xs, bottom = Space.xl),
                horizontalArrangement = Arrangement.spacedBy(Space.gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) Box(
                    Modifier.heightIn(min = Space.titleRow).clickable(role = Role.Button) { step-- }.padding(horizontal = Space.s),
                    contentAlignment = Alignment.Center,
                ) { HudText("‹ BACK", color = c.textDim) }
                // The last step (AI) ends with its own three choices.
                if (step < STEPS - 1) HudChip("NEXT ›", Modifier.weight(1f).heightIn(min = 52.dp), selected = true) { step++ }
                else Spacer(Modifier.weight(1f))
            }
        }
        }
    }
}

private const val STEPS = 4

/** The 40dp mark column before a tip or bullet: a tinted vector, or a bold accent glyph. */
@Composable
private fun TipMark(icon: ImageVector?, glyph: String, width: androidx.compose.ui.unit.Dp = 40.dp) {
    val c = LocalArc.current
    Box(Modifier.width(width), contentAlignment = Alignment.CenterStart) {
        if (icon != null) Image(rememberVectorPainter(icon), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(c.accent))
        else HudText(glyph, color = c.accent, size = 20.sp, weight = FontWeight.Bold)
    }
}

/** What still works with no AI key at all (kept accurate to the code: none of these call a model). */
internal val WorksWithoutAi = listOf(
    "The launcher itself: layouts, app search, widgets, themes and flags",
    "Instant voice commands: \"open WhatsApp\", \"scroll down\", the time, battery, flashlight…",
    "Voice mouse (\"mouse on\", \"up\", \"click\")",
    "Emergency mode",
    "Learn hub reading: Today, news, nearby and markets (without AI summaries)",
    "Offline library",
)

/** "AI Andy runs on AI": what needs a key, who pays, what is sent, and what works without one. */
@Composable
private fun AiStep(onOpenCode: () -> Unit, onOther: () -> Unit, onSkip: () -> Unit) {
    val c = LocalArc.current
    Title("AI $MUSE_NAME runs on AI")
    StepBody(
        "$MUSE_NAME's assistant, screen help, camera explain, AI summaries and step-by-step guidance use an AI service that you " +
            "choose and pay for, or a free model on your own computer (Ollama or LM Studio).",
        c.text,
    )
    listOf(
        ArcIcons.Key to "You add your own key. It's stored encrypted on this phone and never backed up.",
        ArcIcons.Coin to "Costs are usually small and are shown in AI & $MUSE_NAME › Usage & cost. Free mode and a monthly cap are there too.",
        ArcIcons.Upload to "What's sent to your AI provider: your request, plus the text on screen when you ask for screen help. Nothing is sent until you connect.",
    ).forEach { (icon, text) ->
        Row(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
            TipMark(icon, "", width = 32.dp)
            StepBody(text, c.text, Modifier.weight(1f))
        }
    }
    HudChip(
        "PRIVACY POLICY",
        Modifier.padding(top = 12.dp),
        color = c.textDim,
        icon = ArcIcons.PrivacyShield,
        onClick = ::showPrivacyPolicy,
    )
    Spacer(Modifier.height(20.dp))
    ConnectAiButtons(onOpenCode = onOpenCode, onOther = onOther, onSkip = onSkip)
    SectionLabel("WORKS WITHOUT A KEY")
    WorksWithoutAi.forEach { line ->
        Row(Modifier.padding(bottom = 8.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
            HudText("✓", Modifier.width(32.dp), color = c.accent, size = 14.sp, weight = FontWeight.Bold)
            StepBody(line, c.textDim, Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun StepBody(text: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) = BasicText(
    text,
    modifier,
    style = TextStyle(fontFamily = Sans, color = color, fontSize = 15.sp, lineHeight = 21.sp),
)

/** Step headline in the shared title style. */
@Composable
private fun Title(text: String) = BasicText(
    text,
    Modifier.padding(bottom = 18.dp),
    style = Type.Title.copy(color = LocalArc.current.text),
)
