package dev.arc.launcher.ui.zim

import androidx.compose.material.icons.Icons
import android.annotation.SuppressLint
import android.content.Intent
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.arc.launcher.data.voice.VoiceHooks
import dev.arc.launcher.data.zim.ZimHit
import dev.arc.launcher.data.zim.ZimLibrary
import dev.arc.launcher.data.zim.ZimSummary
import dev.arc.launcher.data.zim.ZimText
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.skinScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One article from a ZIM pack, read offline: a WebView fed entirely by [ZimWebClient] (scripts off unless the user
 * turns them on, no network), under reader chrome in the launcher's skin — title search within the pack, home, text
 * size, Read aloud (Andy's voice) and AI summary.
 */
@Composable
fun ZimArticleScreen(
    library: ZimLibrary,
    packId: String,
    path: String,
    onClose: () -> Unit,
    /** False renders the article as plain text (tests, or devices without a working WebView). */
    useWebView: Boolean = true,
    /** Summariser for "AI summary"; defaults to the user's AI provider ([ZimSummary]). */
    summarize: (suspend (String) -> String)? = null,
    /** Tests: show a summary straight away. */
    initialSummary: String? = null,
) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val skin = LocalSkin.current
    val scope = rememberCoroutineScope()
    val pack = remember(packId) { library.pack(packId) }

    var current by remember(packId, path) { mutableStateOf(path) }
    var zoom by remember { mutableIntStateOf(library.textZoom) }
    var scripts by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var webFailed by remember { mutableStateOf(!useWebView) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<ZimHit>>(emptyList()) }
    var summary by remember(current) { mutableStateOf(if (current == path) initialSummary else null) }
    var summarizing by remember(current) { mutableStateOf(false) }

    val title by produceState<String?>(null, current) { value = library.title(packId, current) }

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    fun go(target: String) {
        searching = false
        query = ""
        current = target
        webView?.loadUrl(ZimWebClient.urlFor(packId, target))
    }

    BackHandler {
        val wv = webView
        when {
            searching -> searching = false
            wv != null && wv.canGoBack() -> wv.goBack()
            else -> onClose()
        }
    }

    LaunchedEffect(query) {
        if (query.isBlank()) { suggestions = emptyList(); return@LaunchedEffect }
        delay(100)
        suggestions = library.suggest(packId, query, 8)
    }

    val css = remember(c.bg, c.text, c.textDim, c.accent) {
        ZimWebClient.readerCss(c.bg.toArgb(), c.text.toArgb(), c.textDim.toArgb(), c.accent.toArgb(), dark = c.bg.luminance() < .5f)
    }

    Box(
        Modifier.fillMaxSize().then(if (skin != null) Modifier.skinScreen(skin) else Modifier.background(c.bg))
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().align(Alignment.CenterHorizontally).padding(horizontal = Space.gutter)) {
                SkinTitle(title ?: pack?.title ?: "Article", Modifier.padding(top = Space.screenTop), onClick = onClose)
                if (pack != null) HudText(pack.title, color = c.textDim, size = 11.sp, spacing = 0.5.sp, modifier = Modifier.padding(top = 2.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = Space.s),
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    HudChip("⌕ SEARCH", selected = searching) { searching = !searching }
                    HudChip("⌂ HOME") { scope.launch { library.mainPage(packId)?.let(::go) } }
                    HudChip("A−") { zoom = (zoom - 10).coerceAtLeast(60); library.textZoom = zoom }
                    HudChip("A+") { zoom = (zoom + 10).coerceAtMost(240); library.textZoom = zoom }
                    HudChip("READ ALOUD", icon = dev.arc.launcher.ui.theme.ArcIcons.Campaign) {
                        scope.launch {
                            val text = library.article(packId, current, 4_000)
                            val muse = VoiceHooks.muse
                            when {
                                text.isNullOrBlank() -> toast("Nothing to read on this page")
                                muse == null -> toast("Voice isn't ready yet")
                                else -> muse.say(text)
                            }
                        }
                    }
                    HudChip(if (summarizing) "✦ SUMMARISING…" else "✦ AI SUMMARY") {
                        if (summarizing) return@HudChip
                        val real: suspend (String) -> String = { t -> ZimSummary.summarize(ctx, t) }
                        val fn = summarize ?: real.takeIf { ZimSummary.isAvailable(ctx) }
                        if (fn == null) { toast("Connect an AI in AI settings to get summaries"); return@HudChip }
                        summarizing = true
                        scope.launch {
                            val text = library.article(packId, current, ZimSummary.MAX_INPUT_CHARS)
                            summary = if (text.isNullOrBlank()) null else runCatching { fn(text) }.getOrElse { e -> toast(e.message ?: "Summary failed"); null }
                            summarizing = false
                        }
                    }
                    HudChip(if (scripts) "SCRIPTS ON" else "SCRIPTS OFF", selected = scripts) {
                        scripts = !scripts
                        webView?.reload()
                    }
                }
                if (searching) {
                    ZimField(query, "Search titles in ${pack?.title ?: "this pack"}") { query = it }
                    Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(top = Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        suggestions.forEach { h -> HitRow(h, showPack = false) { go(h.path) } }
                    }
                    Spacer(Modifier.height(Space.s))
                }
                summary?.let { s ->
                    SummaryCard(s, onDismiss = { summary = null })
                    Spacer(Modifier.height(Space.s))
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (webFailed) {
                    TextArticle(library, packId, current, zoom)
                } else {
                    ArticleWebView(
                        library, packId, path, css, zoom, scripts,
                        onCreated = { webView = it },
                        onFailed = { webFailed = true },
                        onPage = { p, newPath -> if (p == packId) current = newPath },
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ArticleWebView(
    library: ZimLibrary,
    packId: String,
    startPath: String,
    css: String,
    zoom: Int,
    scripts: Boolean,
    onCreated: (WebView) -> Unit,
    onFailed: () -> Unit,
    onPage: (String, String) -> Unit,
) {
    val c = LocalArc.current
    val cssNow by androidx.compose.runtime.rememberUpdatedState(css)
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            try {
                WebView(ctx).apply {
                    setBackgroundColor(c.bg.toArgb())
                    settings.apply {
                        javaScriptEnabled = scripts
                        allowFileAccess = false
                        allowContentAccess = false
                        domStorageEnabled = false
                        setGeolocationEnabled(false)
                        setSupportMultipleWindows(false)
                        javaScriptCanOpenWindowsAutomatically = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        builtInZoomControls = true
                        displayZoomControls = false
                        textZoom = zoom
                    }
                    webViewClient = ZimWebClient(
                        library,
                        css = { cssNow },
                        onExternalLink = { uri ->
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        },
                        onPage = onPage,
                    )
                    loadUrl(ZimWebClient.urlFor(packId, startPath))
                    onCreated(this)
                }
            } catch (_: Throwable) {
                // No WebView provider (being updated, or disabled): fall back to the plain-text reader.
                onFailed()
                View(ctx)
            }
        },
        update = { v ->
            val wv = v as? WebView ?: return@AndroidView
            if (wv.settings.textZoom != zoom) wv.settings.textZoom = zoom
            if (wv.settings.javaScriptEnabled != scripts) wv.settings.javaScriptEnabled = scripts
        },
        onRelease = { v -> (v as? WebView)?.destroy() },
    )
}

/** Plain-text rendering of the article (no WebView). */
@Composable
private fun TextArticle(library: ZimLibrary, packId: String, path: String, zoom: Int) {
    val c = LocalArc.current
    val text by produceState<String?>(null, packId, path) { value = library.article(packId, path, 60_000) ?: "This page can't be shown as text." }
    val scale = zoom / 100f
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter, vertical = Space.s)) {
        val t = text ?: return@Column
        val heading = t.substringBefore("\n\n")
        val body = t.substringAfter("\n\n", "")
        BasicText(heading, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = (24 * scale).sp, fontWeight = FontWeight.SemiBold))
        Spacer(Modifier.height(Space.s))
        BasicText(body, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = (16 * scale).sp, lineHeight = (24 * scale).sp))
        Spacer(Modifier.height(Space.xxl))
    }
}

@Composable
private fun SummaryCard(text: String, onDismiss: () -> Unit) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    val shape = skin?.cardShape ?: Shapes.m
    Column(
        Modifier.fillMaxWidth().background(skin?.raised ?: c.surface, shape)
            .border(skin?.borderWidth ?: 1.dp, c.accent.copy(alpha = .6f), shape).padding(Space.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudText("✦ " + ZimSummary.LABEL, Modifier.weight(1f), color = c.accent, size = 11.sp, spacing = 0.5.sp)
            dev.arc.launcher.ui.muse.ReportAnswerAction(text, dev.arc.launcher.data.ai.ReportSource.LEARN)
            HudChip("✕", color = c.textDim, onClick = onDismiss)
        }
        BasicText(
            ZimText.clip(text, 1_500),
            Modifier.padding(top = Space.xs).heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
            style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, lineHeight = 20.sp),
        )
    }
}
