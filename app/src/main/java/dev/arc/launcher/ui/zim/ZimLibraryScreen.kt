package dev.arc.launcher.ui.zim

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.zim.ZimHit
import dev.arc.launcher.data.zim.ZimLibrary
import dev.arc.launcher.data.zim.ZimPackInfo
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.skinScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Opens the built-in ZIM reader from anywhere (the orchestrator, Learn hub, agent tools). */
object ZimNav {
    val open = MutableStateFlow(false)
    /** Article to show on open: (packId, path), or null for the library. */
    val target = MutableStateFlow<Pair<String, String>?>(null)

    fun show(packId: String? = null, path: String? = null) {
        target.value = if (packId != null && path != null) packId to path else null
        open.value = true
    }

    fun close() {
        open.value = false
        target.value = null
    }
}

/** Full-screen reader overlay: the library, or an article once one is chosen. Mount once (e.g. next to LearnHubHost). */
@Composable
fun ZimReaderHost() {
    val ctx = LocalContext.current
    val open by ZimNav.open.collectAsState()
    val target by ZimNav.target.collectAsState()
    val skin = currentSkin()
    androidx.compose.runtime.DisposableEffect(Unit) {
        dev.arc.launcher.ui.emergency.EmergencyHooks.openLibrary = { ZimNav.show() }
        onDispose { dev.arc.launcher.ui.emergency.EmergencyHooks.openLibrary = null }
    }
    // Packs stay mapped while the reader is open; a second after it closes their caches are let go.
    androidx.compose.runtime.LaunchedEffect(open) { if (!open) ZimLibrary.open(ctx).scheduleRelease() }
    AnimatedVisibility(open, enter = skin.enter(), exit = skin.exit()) {
        // The library (its prefs and pack index) is only opened once the reader is first shown.
        val library = remember { ZimLibrary.open(ctx) }
        SkinScope(skin) {
            var article by remember(target) { mutableStateOf(target) }
            val shown = article
            if (shown == null) {
                BackHandler(onBack = ZimNav::close)
                ZimLibraryScreen(library, onOpen = { p, path -> article = p to path }, onClose = ZimNav::close)
            } else {
                ZimArticleScreen(library, shown.first, shown.second, onClose = { article = null })
            }
        }
    }
}

/**
 * The packs the user added (title, language, size, favicon), live title search across them, "Add pack" (document
 * picker) and "Find downloads" (packs the Learn hub downloaded). Tapping a pack opens its main page.
 */
@Composable
fun ZimLibraryScreen(
    library: ZimLibrary,
    onOpen: (packId: String, path: String) -> Unit,
    onClose: () -> Unit,
    /** Tests start with a query typed in. */
    initialQuery: String = "",
    /** Off in tests: skips the automatic scan of DownloadManager on first show. */
    scanDownloads: Boolean = true,
) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val skin = LocalSkin.current
    val scope = rememberCoroutineScope()
    val packs by library.packs.collectAsState()
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var hits by remember { mutableStateOf<List<ZimHit>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            busy = true
            runCatching { library.addDocument(uri) }
                .onSuccess { toast("Added ${it.title}") }
                .onFailure { toast("That file isn't a ZIM pack Andy can read") }
            busy = false
        }
    }

    LaunchedEffect(scanDownloads) { if (scanDownloads) library.findDownloads() }
    LaunchedEffect(query, packs) {
        if (query.isBlank()) { hits = emptyList(); return@LaunchedEffect }
        delay(120)
        hits = library.search(query, 12)
    }

    Box(
        Modifier.fillMaxSize().then(if (skin != null) Modifier.skinScreen(skin) else Modifier.background(c.bg))
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
                .padding(horizontal = Space.gutter),
        ) {
            SkinTitle("Offline library", Modifier.padding(top = Space.screenTop), onClick = onClose)
            Spacer(Modifier.height(Space.s))
            ZimField(query, if (packs.isEmpty()) "Add a pack to search it" else "Search ${packs.size} pack${if (packs.size == 1) "" else "s"} by title") { query = it }
            Row(Modifier.fillMaxWidth().padding(vertical = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip(if (busy) "ADDING…" else "+ ADD PACK") { if (!busy) picker.launch(arrayOf("application/octet-stream", "application/x-zim", "*/*")) }
                HudChip("FIND DOWNLOADS") {
                    scope.launch {
                        val n = library.findDownloads().size
                        toast(if (n == 0) "No new packs in Andy's downloads" else "Added $n pack${if (n == 1) "" else "s"}")
                    }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                if (query.isNotBlank()) {
                    SectionLabel("Titles")
                    if (hits.isEmpty()) Dim("No titles start with \"${query.trim()}\".")
                    hits.forEach { h -> HitRow(h, showPack = packs.size > 1) { onOpen(h.packId, h.path) } }
                    Spacer(Modifier.height(Space.s))
                }
                SectionLabel("Your packs")
                if (packs.isEmpty()) {
                    Dim(
                        "Read Wikipedia and other Kiwix packs (.zim) right here, with no connection. Download one in Learn → " +
                            "Offline, or add a .zim file that's already on the phone.",
                    )
                }
                packs.forEach { p ->
                    PackCard(
                        p,
                        onOpen = { scope.launch { library.mainPage(p.id)?.let { onOpen(p.id, it) } ?: toast("This pack has no start page") } },
                        onRemove = { library.remove(p.id) },
                    )
                }
                Dim("Search matches article titles (full-text search isn't available). Pages open offline; links to other sites open in your browser.")
                Spacer(Modifier.height(Space.xl))
            }
        }
    }
}

@Composable
private fun PackCard(p: ZimPackInfo, onOpen: () -> Unit, onRemove: () -> Unit) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    val shape = skin?.cardShape ?: Shapes.m
    val icon = remember(p.iconPath) { p.iconPath?.let { runCatching { BitmapFactory.decodeFile(it)?.asImageBitmap() }.getOrNull() } }
    Row(
        Modifier.fillMaxWidth().background(skin?.raised ?: c.surface, shape)
            .border(skin?.borderWidth ?: 1.dp, skin?.border ?: c.textDim.copy(alpha = .4f), shape)
            .clickable(onClick = onOpen).padding(Space.m)
            .semantics { contentDescription = "Open ${p.title}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).background(c.accent.copy(alpha = .12f), Shapes.s), contentAlignment = Alignment.Center) {
            if (icon != null) Image(icon, null, Modifier.size(40.dp))
            else HudText(p.title.take(1).uppercase(), color = c.accent, size = 20.sp, weight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).padding(horizontal = Space.m)) {
            HudText(p.title, size = 15.sp, weight = FontWeight.SemiBold, spacing = 0.sp, maxLines = 2)
            val meta = listOf(ZimLibrary.languageName(p.language), ZimLibrary.formatBytes(p.sizeBytes), "%,d entries".format(p.entryCount))
                .filter { it.isNotBlank() }.joinToString(" · ")
            BasicText(meta, style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp))
            if (p.description.isNotBlank()) {
                BasicText(p.description, Modifier.padding(top = 2.dp), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 13.sp, lineHeight = 17.sp), maxLines = 2)
            }
        }
        HudChip("✕", color = c.textDim, onClick = onRemove, modifier = Modifier.semantics { contentDescription = "Remove ${p.title}" })
    }
}

@Composable
internal fun HitRow(h: ZimHit, showPack: Boolean, onClick: () -> Unit) {
    val c = LocalArc.current
    Column(
        Modifier.fillMaxWidth().border(1.dp, c.textDim.copy(alpha = .3f), Shapes.s).clickable(onClick = onClick)
            .padding(horizontal = Space.m, vertical = Space.s),
    ) {
        BasicText(h.title, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium))
        if (showPack) BasicText(h.packTitle, style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 11.sp))
    }
}

@Composable
internal fun ZimField(value: String, hint: String, onChange: (String) -> Unit) {
    val c = LocalArc.current
    Box(Modifier.fillMaxWidth().border(1.dp, c.textDim.copy(alpha = .5f), Shapes.s).padding(horizontal = Space.l, vertical = Space.m)) {
        if (value.isEmpty()) HudText(hint, color = c.textDim, size = 14.sp, spacing = 0.5.sp)
        BasicTextField(
            value, onChange,
            singleLine = true,
            textStyle = TextStyle(color = c.text, fontSize = 15.sp, fontFamily = Sans),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onAny = {}),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
        )
    }
}

@Composable
internal fun Dim(text: String) {
    BasicText(text, style = TextStyle(fontFamily = Sans, color = LocalArc.current.textDim, fontSize = 13.sp, lineHeight = 18.sp))
}
