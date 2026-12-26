package dev.arc.launcher.ui.markets

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.arc.launcher.data.markets.Karat
import dev.arc.launcher.data.markets.MarketSource
import dev.arc.launcher.data.markets.Markets
import dev.arc.launcher.data.markets.MarketsFormat
import dev.arc.launcher.data.markets.MarketsPrefs
import dev.arc.launcher.data.markets.MarketsSnapshot
import dev.arc.launcher.data.markets.Quote
import dev.arc.launcher.data.voice.VoiceHooks
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.ToggleRow
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.floatingSheetShape
import dev.arc.launcher.ui.theme.Space
import java.time.ZoneId

/*
 * The "Markets" card for the Learn & Help hub's Today tab.
 *
 *   MarketsCard()                       // self-loading: cached snapshot first, then Markets.today(context)
 *   MarketsCard(preview = snapshot)     // static (tests / previews): no network, no settings writes
 *
 * Tap the card (or DETAILS) for the detail sheet: every karat, silver, FX, optional Brent/crypto, quote times, the
 * disclaimer, source credits (links) and the opt-in settings list. "Read aloud" speaks through VoiceHooks.muse.
 */

private val UP = Color(0xFF3FB950)

/** Compact markets card. [preview] renders a fixed snapshot (no loading); [zone] formats the quote time. */
@Composable
fun MarketsCard(
    modifier: Modifier = Modifier,
    preview: MarketsSnapshot? = null,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val ctx = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    var force by remember { mutableStateOf(false) }
    // The saved snapshot and the card settings are file/JSON reads: both resolve off the main thread.
    val cached by produceState<Result<MarketsSnapshot?>?>(preview?.let { Result.success(it) }) {
        if (preview == null) value = withContext(Dispatchers.IO) { runCatching { Markets.cached(ctx) } }
    }
    var snapshot by remember { mutableStateOf(preview) }
    var loading by remember { mutableStateOf(preview == null) }
    if (preview == null) cached?.let { saved ->
        LaunchedEffect(version) {
            if (snapshot == null) snapshot = saved.getOrNull()
            loading = true
            snapshot = runCatching { Markets.today(ctx, force) }.getOrNull() ?: snapshot
            loading = false
            force = false
        }
    }
    var open by remember { mutableStateOf(false) }
    val prefs by produceState(preview?.let(::prefsOf), version, preview) {
        if (preview == null) value = withContext(Dispatchers.IO) { runCatching { Markets.settings(ctx).prefs() }.getOrNull() }
    }

    MarketsCardContent(snapshot, loading, zone, modifier, onOpen = { open = true })

    if (open) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().clickable(indication = null, interactionSource = null) { open = false }, contentAlignment = Alignment.BottomCenter) {
                MarketsDetail(
                    snapshot = snapshot,
                    prefs = prefs,
                    zone = zone,
                    modifier = Modifier.fillMaxHeight(.9f).wrapContentHeight(Alignment.Bottom).clickable(indication = null, interactionSource = null) {},
                    onChange = if (preview != null) null else { edit ->
                        edit(Markets.settings(ctx)); version++
                    },
                    onRefresh = if (preview != null) null else { { force = true; version++ } },
                    onClose = { open = false },
                )
            }
        }
    }
}

private fun prefsOf(s: MarketsSnapshot) =
    MarketsPrefs(s.local, s.silver != null, s.brent != null, s.bitcoin != null || s.ether != null, s.fxCodes, moreMarkets = s.brent != null)

/** Stateless card body (public for screenshots). */
@Composable
fun MarketsCardContent(
    snapshot: MarketsSnapshot?,
    loading: Boolean,
    zone: ZoneId = ZoneId.systemDefault(),
    modifier: Modifier = Modifier,
    onOpen: () -> Unit = {},
) {
    val c = LocalArc.current
    Frame(modifier.clickable(role = Role.Button, onClickLabel = "Open market details", onClick = onOpen)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudText("MARKETS" + (snapshot?.local?.let { " · $it" } ?: ""), Modifier.weight(1f), color = c.accent, size = 11.sp, weight = FontWeight.Bold, spacing = 2.sp)
            val time = when {
                snapshot != null && snapshot.hasAnything -> MarketsFormat.time(snapshot.quoteAt, zone) + if (snapshot.stale) " · OLD" else ""
                loading -> "LOADING…"
                else -> ""
            }
            HudText(time, color = if (snapshot?.stale == true) c.danger else c.textDim, size = 10.sp, spacing = .5.sp)
        }
        if (snapshot == null || !snapshot.hasAnything) {
            Body(if (loading) "Fetching today's gold and currency prices…" else snapshot?.errors?.firstOrNull() ?: "Prices unavailable — check the connection")
            return@Frame
        }
        val cur = snapshot.local
        snapshot.goldPerGram(Karat.K24)?.let { g24 ->
            PriceRow("GOLD 24K", "$cur ${MarketsFormat.money(g24)}", "/g", snapshot.gold?.changePct, big = true)
            PriceRow("GOLD 22K", "$cur ${MarketsFormat.money(snapshot.goldPerGram(Karat.K22)!!)}", "/g", null)
        }
        snapshot.silverPerGram()?.let { PriceRow("SILVER", "$cur ${MarketsFormat.money(it)}", "/g", snapshot.silver?.changePct) }
        snapshot.brent?.let { PriceRow("BRENT", "$ ${MarketsFormat.money(it.usd)}", "/bbl", it.changePct) }
        snapshot.bitcoin?.let { PriceRow("BITCOIN", "$ ${MarketsFormat.whole(it.usd)}", "", it.changePct) }
        snapshot.ether?.let { PriceRow("ETHER", "$ ${MarketsFormat.whole(it.usd)}", "", it.changePct) }
        val fx = snapshot.fxRows
        if (fx.isNotEmpty()) {
            Spacer(Modifier.padding(top = Space.xs))
            fx.take(4).chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    pair.forEach { r -> HudText(r.text, Modifier.weight(1f), color = c.text, size = 11.sp, spacing = .3.sp) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        HudText(MarketsSnapshot.DISCLAIMER, Modifier.padding(top = Space.s), color = c.textDim, size = 10.sp, spacing = .3.sp, maxLines = 2)
        Credits(snapshot.sources)
        Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            ReadAloud(snapshot.speech())
            HudChip("DETAILS ›", onClick = onOpen)
        }
    }
}

/** Detail sheet: every karat, silver, FX, opt-ins, times, credits and the settings list. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarketsDetail(
    snapshot: MarketsSnapshot?,
    prefs: MarketsPrefs?,
    zone: ZoneId = ZoneId.systemDefault(),
    modifier: Modifier = Modifier,
    /** Settings edit (null = read-only preview); the caller reloads afterwards. */
    onChange: ((edit: (dev.arc.launcher.data.markets.MarketsSettings) -> Unit) -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    onClose: () -> Unit = {},
) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    // Floats inside the safe area like every sheet, so the frame never runs off the screen edges.
    val shape = skin?.floatingSheetShape ?: Shapes.l
    LazyColumn(
        modifier
            .navigationBarsPadding()
            .padding(start = Space.s, end = Space.s, bottom = Space.s)
            .fillMaxWidth()
            .background(skin?.raised ?: c.surface, shape)
            .border(skin?.borderWidth ?: 1.dp, skin?.border ?: c.textDim.copy(alpha = .4f), shape),
        contentPadding = PaddingValues(Space.l),
    ) {
        item("head", "head") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HudText("MARKETS" + (snapshot?.local?.let { " · $it" } ?: ""), Modifier.weight(1f), color = c.accent, size = 14.sp, weight = FontWeight.Bold, spacing = 2.sp)
                HudChip("✕", onClick = onClose)
            }
        }
        if (snapshot != null && snapshot.hasAnything) {
            val cur = snapshot.local
            snapshot.gold?.let { g ->
                item("gold", "section") {
                    Section("GOLD · MARKET PRICE PER GRAM")
                    Karat.entries.forEach { k ->
                        val v = snapshot.goldPerGram(k) ?: return@forEach
                        PriceRow("${k.label} (${pct(k.purity)})", "$cur ${MarketsFormat.money(v)}", "/g", if (k == Karat.K24) g.changePct else null)
                    }
                    Body("Spot $ ${MarketsFormat.money(g.usd)} per troy ounce" + (snapshot.usdToLocal?.let { r -> " · ${if (snapshot.pegged) "peg" else "rate"} 1 USD = ${MarketsFormat.rate(r)} $cur" } ?: ""))
                    Body(MarketsSnapshot.GRAM_NOTE)
                }
            }
            snapshot.silver?.let { s ->
                item("silver", "section") {
                    Section("SILVER")
                    PriceRow("SILVER 999", "$cur ${MarketsFormat.money(snapshot.silverPerGram()!!)}", "/g", s.changePct)
                    Body("Spot $ ${MarketsFormat.money(s.usd)} per troy ounce")
                }
            }
            if (snapshot.fxRows.isNotEmpty()) item("fx", "section") {
                Section("EXCHANGE RATES")
                snapshot.fxRows.forEach { r -> HudText(r.text, Modifier.padding(top = 4.dp), color = c.text, size = 12.sp, spacing = .3.sp) }
            }
            item("oil-crypto", "section") {
                if (snapshot.brent != null || snapshot.bitcoin != null || snapshot.ether != null) Section("OIL & CRYPTO")
                snapshot.brent?.let { PriceRow("BRENT", "$ ${MarketsFormat.money(it.usd)}", "/bbl", it.changePct) }
                listOf("BITCOIN" to snapshot.bitcoin, "ETHER" to snapshot.ether).forEach { (name, q) ->
                    q ?: return@forEach
                    PriceRow(name, "$ ${MarketsFormat.whole(q.usd)}", snapshot.inLocal(q)?.let { "  $cur ${MarketsFormat.whole(it)}" } ?: "", q.changePct)
                }
            }
            item("times", "section") {
                Section("TIMES")
                times(snapshot, zone).forEach { Body(it) }
                Body(MarketsSnapshot.DISCLAIMER, c.text)
                snapshot.errors.takeIf { it.isNotEmpty() }?.let { Body(it.joinToString(" · "), c.danger) }
                Credits(snapshot.sources, all = true)
                FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    ReadAloud(snapshot.speech())
                    if (onRefresh != null) HudChip("↻ REFRESH", onClick = onRefresh)
                }
            }
        } else item("empty", "body") {
            Body(snapshot?.errors?.firstOrNull() ?: "Prices unavailable — check the connection")
        }
        if (prefs != null) item("prefs", "prefs") {
            Section("SHOW ON THE CARD")
            ToggleRow("Silver", "Price per gram", prefs.silver) { on -> onChange?.invoke { it.setSilver(on) } }
            ToggleRow("Crypto", "Bitcoin and Ether (CoinGecko)", prefs.crypto) { on -> onChange?.invoke { it.setCrypto(on) } }
            // Unlicensed sources are an explicit opt-in, off by default (Play: unauthorised API use).
            ToggleRow(
                "More markets (unofficial source)",
                "Adds Brent crude from Yahoo Finance's unofficial feed: personal use only, may stop working",
                prefs.moreMarkets,
            ) { on -> onChange?.invoke { it.setMoreMarkets(on) } }
            if (prefs.moreMarkets) {
                ToggleRow("Brent crude", "Oil, USD per barrel", prefs.oil) { on -> onChange?.invoke { it.setOil(on) } }
            }
            HudText("CURRENCIES", Modifier.padding(top = Space.m, bottom = Space.s), color = c.textDim, size = 11.sp, spacing = 2.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Markets.MAJORS.filter { it != prefs.local }.forEach { code ->
                    HudChip(code, selected = code in prefs.fx) { onChange?.invoke { it.toggleFx(code) } }
                }
            }
        }
    }
}

private fun pct(p: Double) = if (p == 1.0) "pure" else String.format(java.util.Locale.US, "%.1f%%", p * 100)

private fun times(s: MarketsSnapshot, zone: ZoneId): List<String> = buildList {
    s.gold?.let { add("Metals: ${MarketsFormat.time(it.at, zone)} (${it.source.credit})") }
    if (s.fxRows.isNotEmpty() && s.fxAt > 0) add("Exchange rates: ${MarketsFormat.time(s.fxAt, zone)} (daily)")
    s.brent?.let { add("Brent: ${MarketsFormat.time(it.at, zone)}") }
    (s.bitcoin ?: s.ether)?.let { add("Crypto: ${MarketsFormat.time(it.at, zone)}" + if (it.source == MarketSource.COINGECKO) " · change over 24 h" else "") }
    if (listOfNotNull(s.gold, s.silver).any { it.prevSource == MarketSource.CURRENCY_API }) add("Change: vs the previous daily reference price")
    add("Fetched ${MarketsFormat.time(s.fetchedAt, zone)}" + if (s.stale) " — offline, showing saved prices" else "")
}

// ------------------------------------------------------------------------------------------------ bits

@Composable
private fun Frame(modifier: Modifier, content: @Composable () -> Unit) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    val shape = skin?.cardShape ?: Shapes.m
    Column(
        modifier.fillMaxWidth().background(skin?.raised ?: c.surface, shape)
            .border(skin?.borderWidth ?: 1.dp, skin?.border ?: c.textDim.copy(alpha = .4f), shape)
            .padding(Space.m),
    ) { content() }
}

@Composable
private fun PriceRow(label: String, value: String, unit: String, changePct: Double?, big: Boolean = false) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    val words = changePct?.let { ", " + MarketsFormat.changeWords(it) + " versus the previous day" } ?: ""
    Row(
        Modifier.fillMaxWidth().padding(top = if (big) Space.s else 4.dp).semantics(mergeDescendants = true) {
            contentDescription = "$label $value ${unit.trim()}$words"
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HudText(label, Modifier.width(104.dp), color = c.textDim, size = 11.sp, spacing = 1.sp)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                value,
                style = TextStyle(fontFamily = skin?.font ?: Sans, color = c.text, fontSize = if (big) 20.sp else 15.sp, fontWeight = if (big) FontWeight.SemiBold else FontWeight.Medium),
                maxLines = 1, softWrap = false,
            )
            if (unit.isNotEmpty()) HudText(unit, Modifier.padding(start = 3.dp), color = c.textDim, size = 11.sp, spacing = 0.sp)
        }
        if (changePct != null) {
            val color = when {
                changePct >= 0.005 -> UP
                changePct <= -0.005 -> c.danger
                else -> c.textDim
            }
            HudText(MarketsFormat.change(changePct), color = color, size = 12.sp, weight = FontWeight.Bold, spacing = .3.sp)
        }
    }
}

@Composable
private fun Section(text: String) {
    HudText(text, Modifier.padding(top = Space.l, bottom = 2.dp), color = LocalArc.current.accent, size = 11.sp, spacing = 2.sp)
}

@Composable
private fun Body(text: String, color: Color? = null) {
    BasicText(text, Modifier.padding(top = Space.xs), style = TextStyle(fontFamily = Sans, color = color ?: LocalArc.current.textDim, fontSize = 12.sp, lineHeight = 16.sp))
}

/** Source credits; each one links to its page (ExchangeRate-API requires its link to be visible). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Credits(sources: List<MarketSource>, all: Boolean = false) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    // On the compact card the peg note adds nothing a credit needs; the sheet lists everything.
    val shown = if (all) sources else sources.filter { it != MarketSource.PEG }
    if (shown.isEmpty()) return
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        shown.forEach { s ->
            HudText(
                s.credit + " ↗",
                Modifier.clickable { openLink(ctx, s.url) }.padding(vertical = 4.dp).semantics { contentDescription = "Credit: ${s.credit}" },
                color = c.textDim, size = 10.sp, spacing = .3.sp,
            )
        }
    }
}

@Composable
private fun ReadAloud(text: String) {
    val ctx = LocalContext.current
    HudChip("🔊 READ ALOUD") {
        val muse = VoiceHooks.muse
        if (muse != null) muse.say(text.take(1200)) else Toast.makeText(ctx, "Voice isn't ready yet", Toast.LENGTH_SHORT).show()
    }
}

private fun openLink(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Toast.makeText(ctx, "No browser to open the link", Toast.LENGTH_SHORT).show() }
}
