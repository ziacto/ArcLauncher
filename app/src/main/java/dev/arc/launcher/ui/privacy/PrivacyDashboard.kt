@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.privacy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.data.ai.UsageMeter
import dev.arc.launcher.data.guard.PermissionState
import dev.arc.launcher.data.guard.PrivacyEvent
import dev.arc.launcher.data.guard.PrivacyLog
import dev.arc.launcher.data.guard.PrivacyReport
import dev.arc.launcher.data.guard.PrivacySnapshot
import dev.arc.launcher.data.guard.StoredData
import dev.arc.launcher.ui.GlassLevel
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.HudToast
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.fx.LocalHapticsEnabled
import dev.arc.launcher.ui.glassSurface
import dev.arc.launcher.ui.theme.ArcIcons
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.SkinOpenFx
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.pageEdgeFade
import dev.arc.launcher.ui.theme.skinScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Granted / ok: a calm green that reads on dark, light and AMOLED palettes. */
private val OK = Color(0xFF3FB950)

/** Settings › Privacy & data: loads the numbers off the main thread and handles the Clear / Delete actions. */
@Composable
fun PrivacyDashboard(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var days by rememberSaveable { mutableIntStateOf(7) }
    var reload by remember { mutableIntStateOf(0) }
    val logVersion by PrivacyLog.version.collectAsStateWithLifecycle()
    val usageVersion by remember { UsageMeter.get(ctx).version }.collectAsStateWithLifecycle()
    val snapshot by produceState<PrivacySnapshot?>(null, days, reload, logVersion, usageVersion) {
        value = withContext(Dispatchers.IO) { runCatching { PrivacyReport.snapshot(ctx, days) }.getOrNull() }
    }
    fun clear(kind: StoredData.Kind) = scope.launch {
        // The chat lives with the Muse on the main thread; everything else is file and prefs work.
        if (kind == StoredData.Kind.CHAT) PrivacyReport.clear(ctx, kind) else withContext(Dispatchers.IO) { PrivacyReport.clear(ctx, kind) }
        reload++
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        SkinScope {
            val skin = currentSkin()
            Box(Modifier.fillMaxSize().skinScreen(skin), contentAlignment = Alignment.TopCenter) {
                PrivacyDashboardContent(
                    snapshot = snapshot,
                    onPeriod = { days = it },
                    onManage = { id -> runCatching { ctx.startActivity(PrivacyReport.permissionIntent(ctx, id)) } },
                    onClear = { kind ->
                        clear(kind)
                        HudToast.show(ctx, "Cleared")
                    },
                    onDeleteAll = {
                        scope.launch {
                            PrivacyReport.clear(ctx, StoredData.Kind.CHAT)
                            withContext(Dispatchers.IO) { PrivacyReport.deleteAll(ctx) }
                            reload++
                            HudToast.show(ctx, "All $MUSE_NAME data on this phone was deleted")
                        }
                    },
                    onAppInfo = { runCatching { ctx.startActivity(PrivacyReport.appDetailsIntent(ctx)) } },
                    onClose = onClose,
                )
                SkinOpenFx(skin)
            }
        }
    }
}

/** The dashboard page itself, stateless (public for screenshots). [snapshot] null = still loading. */
@Composable
fun PrivacyDashboardContent(
    snapshot: PrivacySnapshot?,
    onPeriod: (Int) -> Unit,
    onManage: (String) -> Unit,
    onClear: (StoredData.Kind) -> Unit,
    onDeleteAll: () -> Unit,
    onAppInfo: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalArc.current
    var confirm by remember { mutableStateOf(false) }
    BackHandler(enabled = confirm) { confirm = false }
    Column(
        modifier.widthIn(max = 560.dp).fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = Space.gutter),
    ) {
        SkinTitle("Privacy & data", Modifier.padding(top = Space.screenTop, bottom = Space.xs), onClick = onClose)
        LazyColumn(
            Modifier.weight(1f).pageEdgeFade(),
            contentPadding = PaddingValues(top = Space.s, bottom = Space.xxl),
            verticalArrangement = Arrangement.spacedBy(Space.gap),
        ) {
            item("hero") { Hero(snapshot) }
            item("period") {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    val d = snapshot?.days ?: 7
                    HudChip("7 DAYS", selected = d == 7) { onPeriod(7) }
                    HudChip("30 DAYS", selected = d == 30) { onPeriod(30) }
                    Spacer(Modifier.weight(1f))
                    HudText("ON THIS PHONE", color = c.textDim, size = 10.sp, spacing = 1.6.sp)
                }
            }
            if (snapshot == null) {
                item("loading") { PrivacyCard { Body("Counting…") } }
                return@LazyColumn
            }
            item("ai") { AiCard(snapshot) }
            item("counts") { CountGrid(snapshot) }
            item("perms") { PermissionsCard(snapshot.permissions, onManage) }
            item("stored") { StoredCard(snapshot.stored, onClear) }
            item("delete") { DeleteCard(onDelete = { confirm = true }, onAppInfo = onAppInfo) }
            item("foot") {
                Body(
                    "Counts are kept for 35 days, then deleted. They are numbers only: no messages, screens, audio or places. " +
                        "Nothing on this page is backed up or sent anywhere.",
                    Modifier.padding(top = Space.s, start = Space.xs, end = Space.xs), size = 11.sp,
                )
            }
        }
    }
    if (confirm) DeleteAllDialog(onCancel = { confirm = false }, onConfirm = { confirm = false; onDeleteAll() })
}

@Composable
private fun Hero(snapshot: PrivacySnapshot?) {
    val c = LocalArc.current
    PrivacyCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlowBadge(PrivacyIcons.Shield, c.accent, 52.dp, 26.dp)
            Spacer(Modifier.width(Space.l))
            Column(Modifier.weight(1f)) {
                Body("Your data stays here", color = c.text, size = 20.sp, weight = FontWeight.Light)
                Body("$MUSE_NAME counts what it did. It never keeps what it saw, read or heard.", Modifier.padding(top = 2.dp), size = 12.sp)
            }
        }
        if (snapshot != null) {
            Row(Modifier.padding(top = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                StatusPill(if (snapshot.scamGuardOn) "SCAM GUARD ON" else "SCAM GUARD OFF", snapshot.scamGuardOn)
                StatusPill(if (snapshot.ai.freeMode) "FREE MODE ON" else "AI ONLY WHEN YOU ASK", true)
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, on: Boolean) {
    val c = LocalArc.current
    val tint = if (on) c.accent else c.textDim
    Row(
        Modifier.background(tint.copy(alpha = .10f), CircleShape).padding(horizontal = Space.m, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).background(if (on) OK else c.textDim, CircleShape))
        Spacer(Modifier.width(6.dp))
        HudText(text, color = if (on) c.text else c.textDim, size = 10.sp, spacing = 1.2.sp)
    }
}

@Composable
private fun AiCard(s: PrivacySnapshot) {
    val c = LocalArc.current
    val ai = s.ai
    PrivacyCard {
        HudText("AI REQUESTS SENT", color = c.textDim, size = 10.sp, spacing = 1.6.sp)
        Row(Modifier.padding(top = Space.xs), verticalAlignment = Alignment.Bottom) {
            Body(UsageMeter.count(ai.calls), color = c.text, size = 44.sp, weight = FontWeight.Light)
            Spacer(Modifier.width(Space.s))
            Body("in ${s.days} days", Modifier.padding(bottom = 9.dp), size = 13.sp)
            Spacer(Modifier.weight(1f))
            Column(Modifier.padding(bottom = 6.dp), horizontalAlignment = Alignment.End) {
                Body("≈ ${UsageMeter.money(ai.usd)}", color = c.text, size = 17.sp, weight = FontWeight.Medium)
                Body(
                    when {
                        ai.includedCalls > 0 && ai.includedCalls == ai.calls -> "in your plan"
                        ai.unpricedCalls > 0 -> "est. · ${ai.unpricedCalls} unpriced"
                        else -> "estimated cost"
                    },
                    size = 11.sp,
                )
            }
        }
        Body("Sent only to the AI you connected, when you asked.", size = 12.sp)
        if (ai.byFeature.isEmpty()) {
            Body("No AI requests in this period.", Modifier.padding(top = Space.m), color = c.text, size = 13.sp)
        } else {
            val max = ai.byFeature.maxOf { it.second.calls }.coerceAtLeast(1)
            Column(Modifier.padding(top = Space.m), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                ai.byFeature.take(6).forEach { (label, t) ->
                    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "$label: ${t.calls} requests" }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Body(label, Modifier.weight(1f), color = c.text, size = 13.sp, maxLines = 2)
                            if (t.usd > 0) Body(UsageMeter.money(t.usd), Modifier.padding(end = Space.s), size = 11.sp)
                            HudText(UsageMeter.count(t.calls), color = c.text, size = 12.sp, spacing = .4.sp)
                        }
                        MeterBar(t.calls.toFloat() / max, c.accent, Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
    }
}

private data class Stat(val event: PrivacyEvent, val icon: ImageVector, val title: String, val caption: String)

private val STATS = listOf(
    Stat(PrivacyEvent.SCREEN_READ, PrivacyIcons.Eye, "Screen reads", "by the agent, for your tasks"),
    Stat(PrivacyEvent.SCREENSHOT, PrivacyIcons.Image, "Screenshots", "sent with your questions"),
    Stat(PrivacyEvent.LOCATION, Icons.Filled.LocationOn, "Location", "times your position was used"),
    Stat(PrivacyEvent.MIC, ArcIcons.Mic, "Microphone", "listening sessions you started"),
    Stat(PrivacyEvent.SCAN, Icons.Filled.Notifications, "Scanned", "messages checked by Scam guard"),
    Stat(PrivacyEvent.SCAM, Icons.Filled.Warning, "Scams caught", "warnings shown to you"),
)

@Composable
private fun CountGrid(s: PrivacySnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        STATS.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.gap)) {
                row.forEach { st -> StatTile(st, s.counts[st.event] ?: 0L, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun StatTile(st: Stat, n: Long, modifier: Modifier) {
    val c = LocalArc.current
    val danger = LocalSkin.current?.danger ?: c.danger
    val tint = if (st.event == PrivacyEvent.SCAM && n > 0) danger else c.accent
    Column(
        modifier.glassSurface().padding(Space.l).semantics(mergeDescendants = true) { contentDescription = "${st.title}: $n, ${st.caption}" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlowBadge(st.icon, tint, 30.dp, 15.dp)
            Spacer(Modifier.weight(1f))
            Body(UsageMeter.count(n), color = if (n == 0L) c.textDim else c.text, size = 26.sp, weight = FontWeight.Light)
        }
        HudText(st.title.uppercase(), Modifier.padding(top = Space.m), color = c.text, size = 11.sp, spacing = 1.2.sp)
        Body(st.caption, Modifier.padding(top = 2.dp), size = 11.sp, maxLines = 2)
    }
}

@Composable
private fun PermissionsCard(perms: List<PermissionState>, onManage: (String) -> Unit) {
    val c = LocalArc.current
    PrivacyCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudText("PERMISSIONS", Modifier.weight(1f), color = c.textDim, size = 10.sp, spacing = 1.6.sp)
            HudText("${perms.count { it.granted }}/${perms.size} ALLOWED", color = c.textDim, size = 10.sp, spacing = 1.sp)
        }
        perms.forEachIndexed { i, p ->
            if (i > 0) Hairline()
            Row(Modifier.padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(if (p.granted) OK else c.textDim.copy(alpha = .5f), CircleShape))
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    Body(p.name, color = c.text, size = 14.sp, weight = FontWeight.Medium)
                    Body((if (p.granted) "Allowed · " else "Off · ") + p.purpose, size = 11.sp, maxLines = 2)
                }
                Spacer(Modifier.width(Space.s))
                HudChip(if (p.granted) "REVOKE" else "ALLOW", color = if (p.granted) c.text else c.accent) { onManage(p.id) }
            }
        }
        Body("Opens Android's own settings page, where you decide.", Modifier.padding(top = Space.s), size = 11.sp)
    }
}

@Composable
private fun StoredCard(items: List<StoredData>, onClear: (StoredData.Kind) -> Unit) {
    val c = LocalArc.current
    PrivacyCard {
        HudText("STORED ON THIS PHONE", color = c.textDim, size = 10.sp, spacing = 1.6.sp)
        items.forEachIndexed { i, d ->
            if (i > 0) Hairline()
            Row(Modifier.padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Body(d.label, color = c.text, size = 14.sp, weight = FontWeight.Medium)
                        d.bytes?.let { HudText(PrivacyReport.bytes(it), Modifier.padding(start = Space.s), color = c.accent, size = 11.sp, spacing = .4.sp) }
                    }
                    Body(d.detail, size = 11.sp, maxLines = 2)
                }
                if (d.clearable) {
                    Spacer(Modifier.width(Space.s))
                    HudChip("CLEAR", color = c.textDim) { onClear(d.kind) }
                }
            }
        }
    }
}

@Composable
private fun DeleteCard(onDelete: () -> Unit, onAppInfo: () -> Unit) {
    val c = LocalArc.current
    val danger = LocalSkin.current?.danger ?: c.danger
    PrivacyCard {
        HudChip("DELETE ALL $MUSE_NAME DATA".uppercase(), Modifier.fillMaxWidth(), color = danger, icon = Icons.Filled.Delete, onClick = onDelete)
        Body(
            "Clears the cache, the wake-word pack, the chat, $MUSE_NAME's memory, AI usage counts, these counters and the scam history. " +
                "Your home layout and AI connection stay.",
            Modifier.padding(top = Space.s), size = 11.sp,
        )
        HudChip("APP INFO › CLEAR EVERYTHING", Modifier.padding(top = Space.s), color = c.textDim, onClick = onAppInfo)
    }
}

@Composable
private fun DeleteAllDialog(onCancel: () -> Unit, onConfirm: () -> Unit) {
    val c = LocalArc.current
    val danger = LocalSkin.current?.danger ?: c.danger
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    Dialog(onDismissRequest = onCancel) {
        SkinScope {
            Column(Modifier.fillMaxWidth().glassSurface(level = GlassLevel.Sheet).padding(Space.sheet)) {
                GlowBadge(Icons.Filled.Delete, danger, 48.dp, 24.dp)
                Body("Delete all $MUSE_NAME data?", Modifier.padding(top = Space.l), color = c.text, size = 22.sp, weight = FontWeight.Light)
                Body(
                    "This removes the cache, the offline wake-word pack, the current chat, everything $MUSE_NAME remembers about you, " +
                        "AI usage counts, privacy counters and the scam history. It can't be undone.",
                    Modifier.padding(top = Space.s), size = 13.sp,
                )
                Row(Modifier.padding(top = Space.xl).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.End)) {
                    HudChip("CANCEL", color = c.textDim, onClick = onCancel)
                    HudChip("DELETE", color = danger, icon = Icons.Filled.Delete) { Haptics.reject(view, haptics); onConfirm() }
                }
            }
        }
    }
}
