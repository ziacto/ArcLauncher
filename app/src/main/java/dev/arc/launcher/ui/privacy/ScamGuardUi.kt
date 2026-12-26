@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.privacy

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.data.NotificationHub
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.data.guard.ScamAlert
import dev.arc.launcher.data.guard.ScamGuard
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.HudToast
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.ToggleRow
import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.fx.LocalHapticsEnabled
import dev.arc.launcher.ui.glassSurface
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.SkinScope

/** The exact disclosure shown before Scam guard turns on (Play User Data: prominent, in-app, before access). */
const val SCAM_GUARD_DISCLOSURE = "$MUSE_NAME checks new message notifications on your phone for scam signs. Nothing leaves your phone."

/** What a scam warning teaches, behind "Learn why". */
internal val SCAM_TIPS = listOf(
    "Banks, du, e&, the police and couriers never ask for a code, PIN or card number by message or call.",
    "Open your bank or courier app yourself instead of tapping a link in a message.",
    "A real address ends in the company's own domain, like emiratesnbd.com or aramex.com.",
    "Pressure (“within 24 hours”, “final notice”) is a scam's favourite tool. Take your time.",
)

/**
 * The newest unread scam warning as a card at the top of home. Mount once in the home box (ArcApp), next to the
 * occasion banner: `dev.arc.launcher.ui.privacy.ScamWarningHost()`. Shows nothing while there's no new warning.
 */
@Composable
fun BoxScope.ScamWarningHost() {
    val ctx = LocalContext.current
    val store = remember { ScamGuard.store(ctx) }
    val alerts by store.alerts.collectAsStateWithLifecycle()
    val top = alerts.firstOrNull { it.status == ScamAlert.Status.NEW }
    val last = remember { arrayOfNulls<ScamAlert>(1) }
    top?.let { last[0] = it }
    AnimatedVisibility(
        top != null,
        modifier = Modifier.align(Alignment.TopCenter),
        enter = slideInVertically(Motion.emphasized(Motion.Medium)) { -it / 2 } + fadeIn(Motion.fade(Motion.Short)),
        exit = slideOutVertically(Motion.exit(Motion.Short)) { -it / 2 } + fadeOut(Motion.fade(Motion.Short)),
    ) {
        val a = last[0] ?: return@AnimatedVisibility
        ScamWarningCard(
            alert = a,
            sender = ScamGuard.senderOf(a.id),
            modifier = Modifier.statusBarsPadding().padding(top = Space.titleRow + Space.s, start = Space.gutter, end = Space.gutter).widthIn(max = 560.dp),
            onDismiss = { ScamGuard.dismiss(ctx, a.id) },
            onSafe = { ScamGuard.markSafe(ctx, a.id); HudToast.show(ctx, "Marked safe. $MUSE_NAME won't warn about this sender again.") },
        )
    }
}

/** One scam warning: what was found, why it matters, and Dismiss / Mark safe / Learn why. Stateless apart from the fold. */
@Composable
fun ScamWarningCard(
    alert: ScamAlert,
    sender: String?,
    onDismiss: () -> Unit,
    onSafe: () -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
    learnOpen: Boolean = false,
) {
    val c = LocalArc.current
    val danger = LocalSkin.current?.danger ?: c.danger
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    var learn by rememberSaveable(alert.id) { mutableStateOf(learnOpen) }
    val shape = currentSkin().cardShape
    Column(
        modifier
            .fillMaxWidth()
            .glassSurface(shape)
            // A warm danger glow from the top-left corner: reads as a warning on every theme without shouting.
            .drawBehind {
                drawRect(Brush.radialGradient(listOf(danger.copy(alpha = .20f), Color.Transparent), Offset(0f, 0f), size.maxDimension * .75f))
            }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(Space.l),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            GlowBadge(Icons.Filled.Warning, danger, 44.dp, 22.dp)
            Spacer(Modifier.width(Space.m))
            Column(Modifier.weight(1f)) {
                HudText(
                    "SCAM GUARD · ${alert.appLabel.uppercase()} · ${ago(alert.at, now)}",
                    color = danger, size = 10.sp, weight = FontWeight.Bold, spacing = 1.4.sp,
                )
                Body("This message looks like a scam", Modifier.padding(top = Space.xs), color = c.text, size = 17.sp, weight = FontWeight.Medium)
                if (!sender.isNullOrBlank()) Body("From $sender", Modifier.padding(top = 2.dp), size = 12.sp, maxLines = 1)
            }
            RiskDial(alert.score, danger)
        }
        Column(Modifier.padding(top = Space.m), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            alert.reasons.take(3).forEach { r ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 7.dp).size(5.dp).background(danger, CircleShape))
                    Spacer(Modifier.width(Space.s))
                    Body(r, color = c.text.copy(alpha = .86f), size = 13.sp)
                }
            }
        }
        Row(
            Modifier.padding(top = Space.m).fillMaxWidth().background(c.text.copy(alpha = .05f), Shapes.s).padding(horizontal = Space.m, vertical = Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.foundation.Image(
                androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Filled.Lock), null, Modifier.size(14.dp),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(c.accent),
            )
            Spacer(Modifier.width(Space.s))
            Body("Never share codes, PINs or card details.", color = c.text, size = 12.sp, weight = FontWeight.Medium)
        }
        AnimatedVisibility(learn, enter = expandVertically(Motion.emphasized(Motion.Medium)) + fadeIn(), exit = shrinkVertically(Motion.exit()) + fadeOut()) {
            Column(Modifier.padding(top = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                HudText("HOW TO STAY SAFE", color = c.textDim, size = 10.sp, spacing = 1.6.sp)
                SCAM_TIPS.forEachIndexed { i, t ->
                    Row {
                        HudText("0${i + 1}", Modifier.width(24.dp), color = c.accent, size = 11.sp)
                        Body(t, size = 12.sp)
                    }
                }
                Body("Checked on this phone by $MUSE_NAME. The message itself was not saved or sent anywhere.", size = 11.sp)
            }
        }
        FlowRow(
            Modifier.padding(top = Space.m),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            // Icons only on the decisive action, so all three fit one row on a 360dp phone.
            HudChip("DISMISS", color = c.textDim) { onDismiss() }
            HudChip("MARK SAFE", icon = Icons.Filled.Check, color = c.text) { Haptics.confirm(view, haptics); onSafe() }
            HudChip(if (learn) "HIDE TIPS" else "LEARN WHY", selected = learn) { learn = !learn }
        }
    }
}

/** A compact ring with the risk score in its centre. */
@Composable
private fun RiskDial(score: Int, color: Color) {
    val c = LocalArc.current
    Box(
        Modifier.size(44.dp).drawBehind {
            val stroke = 3.dp.toPx()
            val inset = stroke / 2f
            val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
            drawArc(c.textDim.copy(alpha = .2f), 0f, 360f, false, Offset(inset, inset), arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            drawArc(color, -90f, 360f * score.coerceIn(0, 100) / 100f, false, Offset(inset, inset), arcSize,
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            HudText("$score", color = c.text, size = 13.sp, weight = FontWeight.Bold, spacing = 0.sp)
            HudText("RISK", color = c.textDim, size = 7.sp, spacing = .8.sp)
        }
    }
}

private fun ago(at: Long, now: Long): String {
    val d = (now - at).coerceAtLeast(0)
    return when {
        d < DateUtils.MINUTE_IN_MILLIS -> "NOW"
        d < DateUtils.HOUR_IN_MILLIS -> "${d / DateUtils.MINUTE_IN_MILLIS} MIN AGO"
        d < DateUtils.DAY_IN_MILLIS -> "${d / DateUtils.HOUR_IN_MILLIS} H AGO"
        else -> "${d / DateUtils.DAY_IN_MILLIS} D AGO"
    }
}

/**
 * Settings › Privacy & safety: the Scam guard switch (with its disclosure), the latest warning, and the way into the
 * privacy dashboard.
 */
@Composable
fun PrivacySettingsSection() {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val store = remember { ScamGuard.store(ctx) }
    val on by store.enabled.collectAsStateWithLifecycle()
    val alerts by store.alerts.collectAsStateWithLifecycle()
    var disclose by remember { mutableStateOf(false) }
    var dashboard by rememberSaveable { mutableStateOf(false) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    SectionLabel("PRIVACY & SAFETY")
    ToggleRow("Scam guard", "Warns you when an SMS, chat or e-mail looks like a scam. Checked on this phone only", on) { want ->
        if (want) disclose = true else store.setEnabled(false)
    }
    if (on) {
        val access = remember(on) { NotificationHub.isAccessGranted(ctx) }
        if (!access) HudChip("◈ ALLOW NOTIFICATION ACCESS FOR SCAM GUARD", Modifier.fillMaxWidth().padding(bottom = Space.s)) {
            runCatching { ctx.startActivity(NotificationHub.accessIntent()) }
        }
        val recent = alerts.size
        Body(
            if (recent == 0) "No scam warnings in the last 30 days." else "$recent scam warning${if (recent == 1) "" else "s"} in the last 30 days.",
            Modifier.padding(bottom = Space.s), size = 12.sp,
        )
        alerts.firstOrNull { it.status == ScamAlert.Status.NEW }?.let { a ->
            ScamWarningCard(a, ScamGuard.senderOf(a.id), onDismiss = { ScamGuard.dismiss(ctx, a.id) }, onSafe = { ScamGuard.markSafe(ctx, a.id) }, modifier = Modifier.padding(bottom = Space.m))
        }
    }
    HudChip("PRIVACY & DATA", Modifier.fillMaxWidth(), icon = PrivacyIcons.Shield) { dashboard = true }
    Body("What $MUSE_NAME used in the last 7 or 30 days, your permissions and the data on this phone.", Modifier.padding(top = Space.s), size = 12.sp)
    // Play: the privacy policy is one tap from Settings' top level, not only from AI setup.
    HudChip("PRIVACY POLICY", Modifier.fillMaxWidth().padding(top = Space.s), color = LocalArc.current.textDim) {
        dev.arc.launcher.ui.overlay.showPrivacyPolicy()
    }

    if (disclose) ScamGuardDisclosure(
        onCancel = { disclose = false },
        onAccept = {
            disclose = false
            store.setEnabled(true)
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) runCatching { askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }
            if (!NotificationHub.isAccessGranted(ctx)) runCatching { ctx.startActivity(NotificationHub.accessIntent()) }
            else HudToast.show(ctx, "Scam guard is on")
        },
    )
    if (dashboard) PrivacyDashboard(onClose = { dashboard = false })
}

/** The prominent disclosure: what is read, where it goes (nowhere), what is kept, and how to turn it off. */
@Composable
fun ScamGuardDisclosure(onCancel: () -> Unit, onAccept: () -> Unit) {
    Dialog(onDismissRequest = onCancel) {
        SkinScope {
            ScamGuardDisclosureCard(onCancel, onAccept)
        }
    }
}

@Composable
fun ScamGuardDisclosureCard(onCancel: () -> Unit, onAccept: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    Column(modifier.fillMaxWidth().glassSurface(level = dev.arc.launcher.ui.GlassLevel.Sheet).padding(Space.sheet)) {
        GlowBadge(PrivacyIcons.Shield, c.accent, 52.dp, 26.dp)
        Body("Turn on Scam guard?", Modifier.padding(top = Space.l), color = c.text, size = 22.sp, weight = FontWeight.Light)
        Body(SCAM_GUARD_DISCLOSURE, Modifier.padding(top = Space.s), color = c.text, size = 15.sp, weight = FontWeight.Medium)
        Column(Modifier.padding(top = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            listOf(
                "Only SMS, chat and e-mail notifications are checked, using notification access.",
                "Messages are read in memory and never saved. A warning keeps only the app, the time and the reasons, for 30 days.",
                "No AI, no internet: the check runs on this phone.",
                "Turn it off any time here, or remove notification access in Android settings.",
            ).forEach { t ->
                Row {
                    Box(Modifier.padding(top = 7.dp).size(4.dp).background(c.accent, CircleShape))
                    Spacer(Modifier.width(Space.s))
                    Body(t, size = 13.sp)
                }
            }
        }
        Row(Modifier.padding(top = Space.xl).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.End)) {
            HudChip("NOT NOW", color = c.textDim, onClick = onCancel)
            HudChip("TURN ON", primary = true, onClick = onAccept)
        }
    }
}
