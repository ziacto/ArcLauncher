@file:OptIn(ExperimentalFoundationApi::class)

package dev.arc.launcher.ui.overlay

import dev.arc.launcher.data.ai.MUSE_NAME
import android.content.Context
import android.graphics.Rect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import dev.arc.launcher.ui.theme.ArcIcons
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.Actions
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.AppSearch
import dev.arc.launcher.ui.AppIconImage
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.liquidGlass
import dev.arc.launcher.ui.GlassLevel
import dev.arc.launcher.ui.BlurBehind
import dev.arc.launcher.ui.glassBlurSupported
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalAskMuse
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.Skin
import dev.arc.launcher.ui.theme.SkinKind
import dev.arc.launcher.ui.theme.SkinOpenFx
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.skinScreen

private val AskStarters = setOf(
    "what", "whats", "what's", "how", "when", "where", "who", "why", "set", "open", "call", "text", "message",
    "remind", "turn", "play", "navigate", "take", "show", "find", "tell", "start", "send", "is", "can", "should",
    "add", "book", "schedule", "create", "make", "put", "email", "write", "reply", "search", "go", "order", "please",
)

/**
 * A query reads as a question or command for the Muse when it ends with '?', or has several words and
 * starts with an action/question word; or when nothing installed matches it at all.
 */
internal fun looksLikeAsk(query: String, hasAppMatch: Boolean): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return false
    if (q.endsWith("?")) return true
    val first = q.substringBefore(' ').lowercase()
    if (' ' in q && first in AskStarters) return true
    return !hasAppMatch && q.length >= 3
}

/** Most recently launched app keys, newest first, read from the launch history the arc's RECENT mode uses. */
internal fun recentKeys(raw: String, limit: Int = 8): List<String> =
    raw.split('\n').mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size != 3) null else parts[0] to (parts[2].toLongOrNull() ?: 0L)
    }.sortedByDescending { it.second }.map { it.first }.take(limit)

/** The header's count, in plain words; HUD and Retro shout it, Terminal keeps its console voice. */
internal fun searchCount(kind: SkinKind, query: String, results: Int, total: Int): String {
    val n = if (query.isBlank()) total else results
    if (kind == SkinKind.TERMINAL) return if (query.isNotBlank() && n == 0) "0 hits" else "$n ${if (query.isBlank()) "apps" else "hits"}"
    val plain = if (query.isNotBlank() && n == 0) "No matches" else "$n ${if (n == 1) "app" else "apps"}"
    return if (kind == SkinKind.HUD || kind == SkinKind.RETRO) plain.uppercase() else plain
}

private const val GridColumns = 4

/**
 * Doubles as the app drawer. The search field is pinned above the keyboard; above it, apps come first
 * (recent apps in a 4-column grid plus the full list while the query is empty, ranked matches while typing),
 * then the web, Wikipedia and Ask rows. Every open starts with an empty query and the keyboard up.
 */
@Composable
fun SearchOverlay(
    visible: Boolean,
    apps: List<AppInfo>,
    autoLaunch: Boolean,
    onLaunch: (AppInfo, Rect?) -> Unit,
    onLongPress: (AppInfo) -> Unit,
    onClose: () -> Unit,
) {
    val skin = currentSkin()
    // Hoisted out of the animated content so a reopen during the exit animation (or while the launcher was
    // stopped mid-exit by an app launch) still starts clean: cleared on every hidden -> visible edge.
    val queryState = remember { mutableStateOf("") }
    val lastVisible = remember { booleanArrayOf(visible) }
    if (visible != lastVisible[0]) {
        if (visible) queryState.value = ""
        lastVisible[0] = visible
    }
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
        SkinScope(skin) {
            val c = LocalArc.current
            val ctx = LocalContext.current
            val askMuse = LocalAskMuse.current
            val keyboard = LocalSoftwareKeyboardController.current
            var query by queryState
            val focus = remember { FocusRequester() }
            val results = remember(query, apps) { AppSearch.rank(apps, query) }
            val ask = remember(query, results) { looksLikeAsk(query, results.isNotEmpty()) }
            val recents = remember(apps, visible) {
                val raw = ctx.getSharedPreferences("arc_prefs", Context.MODE_PRIVATE).getString("usage", "").orEmpty()
                val byKey = apps.associateBy { it.key }
                recentKeys(raw, limit = GridColumns * 2).mapNotNull { byKey[it] }
            }

            LaunchedEffect(visible) {
                if (visible) {
                    runCatching { focus.requestFocus() }
                    keyboard?.show()
                }
            }
            // Keyed on the query only, so a background app-list refresh can't launch the same app twice.
            LaunchedEffect(query) {
                if (autoLaunch && query.isNotBlank() && results.size == 1 && !ask) onLaunch(results[0], null)
            }

            // Glass: the static home behind is blurred (API 31+), so the translucent console never shows ghost text.
            val glassy = skin.glass && LocalGlass.current
            BlurBehind(glassy)
            Box(Modifier.fillMaxSize().skinScreen(skin, alpha = if (glassy) (if (glassBlurSupported) .88f else .96f) else 1f)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { keyboard?.hide() } }
                        .readableWidth()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = Space.gutter),
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Space.titleRow).padding(top = Space.screenTop, bottom = Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkinTitle(if (skin.kind == SkinKind.TERMINAL) "Query console" else "Search")
                        Spacer(Modifier.weight(1f))
                        HudText(searchCount(skin.kind, query, results.size, apps.size), color = c.textDim, size = 11.sp)
                        Spacer(Modifier.width(Space.s))
                        Box(
                            Modifier
                                .size(Space.titleRow)
                                .offset(x = Space.m)
                                .clickable(role = Role.Button, onClick = onClose)
                                .semantics { contentDescription = "Close search" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(rememberVectorPainter(Icons.Outlined.Close), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(c.text))
                        }
                    }

                    // Top-anchored and keyed: rows slide into place as the ranking changes, nothing jumps while typing.
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = Space.s)) {
                        val q = query.trim()
                        if (q.isEmpty()) {
                            if (recents.isNotEmpty()) {
                                item(key = "h-recent") { SectionLabel(skin, "Recent", Modifier.animateItem()) }
                                recents.chunked(GridColumns).forEachIndexed { i, row ->
                                    item(key = "recent-$i") { RecentRow(skin, row, onLaunch, onLongPress, Modifier.animateItem()) }
                                }
                            }
                            if (results.isNotEmpty()) item(key = "h-all") { SectionLabel(skin, "All apps", Modifier.animateItem()) }
                        }
                        items(results, key = { it.key }) { app ->
                            ResultRow(skin, app, q, best = q.isNotEmpty() && !ask && app === results.firstOrNull(), onLaunch, onLongPress, Modifier.animateItem())
                        }
                        if (q.isNotEmpty()) {
                            if (results.isEmpty()) item(key = "none") {
                                Box(Modifier.animateItem().fillMaxWidth().heightIn(min = Space.titleRow), contentAlignment = Alignment.CenterStart) {
                                    HudText("No apps match", color = c.textDim, size = 13.sp)
                                }
                            }
                            item(key = "h-more") { SectionLabel(skin, "More", Modifier.animateItem()) }
                            item(key = "web") {
                                ActionRow(Icons.Outlined.Search, "Search the web for “$q”", Modifier.animateItem()) { Actions.webSearch(ctx, q) }
                            }
                            item(key = "learn") {
                                ActionRow(ArcIcons.MenuBook, "Look up “$q” on Wikipedia", Modifier.animateItem()) {
                                    dev.arc.launcher.ui.learn.LearnNav.open(q); onClose()
                                }
                            }
                            item(key = "ask") { AskMuseRow(skin, q, primary = ask, Modifier.animateItem()) { askMuse(q) } }
                        }
                    }

                    SkinSearchBar(
                        skin = skin,
                        query = query,
                        onQuery = { query = it },
                        focus = focus,
                        onGo = {
                            val best = results.firstOrNull()
                            when {
                                ask -> askMuse(query.trim())
                                best != null -> onLaunch(best, null)
                                query.isNotBlank() -> Actions.webSearch(ctx, query)
                            }
                        },
                    )
                }
                SkinOpenFx(skin)
            }
        }
    }
}

@Composable
private fun SectionLabel(skin: Skin, text: String, modifier: Modifier = Modifier) {
    HudText(
        skin.section(text),
        modifier.fillMaxWidth().padding(top = Space.m, bottom = Space.xs),
        color = LocalArc.current.textDim,
        size = 11.sp,
    )
}

/** One row of the recent-apps grid: four equal cells, icon over a one-line label. */
@Composable
private fun RecentRow(
    skin: Skin,
    row: List<AppInfo>,
    onLaunch: (AppInfo, Rect?) -> Unit,
    onLongPress: (AppInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalArc.current
    Row(modifier.fillMaxWidth()) {
        for (i in 0 until GridColumns) {
            val app = row.getOrNull(i)
            if (app == null) { Spacer(Modifier.weight(1f)); continue }
            val coords = remember(app.key) { arrayOfNulls<LayoutCoordinates>(1) }
            Column(
                Modifier
                    .weight(1f)
                    .clip(skin.cardShape)
                    .combinedClickable(
                        onClick = { onLaunch(app, coords[0]?.boundsInRoot()?.let { Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) }) },
                        onLongClick = { onLongPress(app) },
                    )
                    .padding(vertical = Space.s),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AppIconImage(app, 44.dp, Modifier.onGloballyPositioned { coords[0] = it })
                Spacer(Modifier.height(Space.xs))
                BasicText(
                    app.label,
                    Modifier.padding(horizontal = Space.xs),
                    style = TextStyle(color = c.text, fontSize = 12.sp, fontFamily = skin.font, textAlign = TextAlign.Center),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A secondary action under the apps (web, Wikipedia): an accent vector and label, one 48dp row. */
@Composable
private fun ActionRow(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalArc.current
    Row(
        modifier
            .fillMaxWidth()
            .height(Space.titleRow)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(RowLead), contentAlignment = Alignment.Center) {
            Image(rememberVectorPainter(icon), null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(c.accent))
        }
        Spacer(Modifier.width(Space.m))
        HudText(label, Modifier.weight(1f), color = c.text, size = 14.sp)
    }
}

/** Ask the Muse: a plain 48dp row, lifted onto a soft accent glass when the query reads as a question. */
@Composable
private fun AskMuseRow(skin: Skin, query: String, primary: Boolean, modifier: Modifier = Modifier, onAsk: () -> Unit) {
    val c = LocalArc.current
    val shape = skin.cardShape
    Row(
        modifier
            .fillMaxWidth()
            .height(Space.titleRow)
            .then(
                if (primary) Modifier
                    .background(c.accent.copy(alpha = .10f), shape)
                    .border(1.dp, c.accent.copy(alpha = .5f), shape)
                else Modifier
            )
            .clip(shape)
            .clickable(role = Role.Button, onClickLabel = "Ask $MUSE_NAME", onClick = onAsk),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(RowLead), contentAlignment = Alignment.Center) {
            HudText("✦", color = c.accent, size = 18.sp, weight = FontWeight.Bold)
        }
        Spacer(Modifier.width(Space.m))
        HudText(
            if (skin.kind == SkinKind.TERMINAL) "${MUSE_NAME.lowercase()} --ask \"$query\"" else "Ask $MUSE_NAME: “$query”",
            Modifier.weight(1f).padding(end = Space.m),
            color = c.text,
            size = 14.sp,
            weight = if (primary) FontWeight.Bold else FontWeight.Medium,
        )
        if (primary) HudText(if (skin.kind == SkinKind.TERMINAL) "[enter]" else "⏎", Modifier.padding(end = Space.m), color = c.accent, size = 14.sp)
    }
}

/** Width of a row's leading slot (app icon or action glyph), so icons and labels line up down the list. */
private val RowLead = 32.dp

/** The input bar in each skin's own idiom. */
@Composable
private fun SkinSearchBar(
    skin: Skin,
    query: String,
    onQuery: (String) -> Unit,
    focus: FocusRequester,
    onGo: () -> Unit,
) {
    val c = LocalArc.current
    val glass = LocalGlass.current && skin.glass
    val big = skin.kind == SkinKind.MINIMAL
    val textStyle = TextStyle(
        color = c.text,
        fontSize = if (big) 26.sp else 17.sp,
        fontFamily = skin.font,
        fontWeight = if (big) FontWeight.Light else if (skin.kind == SkinKind.RETRO) FontWeight.Bold else FontWeight.Normal,
        letterSpacing = skin.tracking.sp,
        shadow = if (skin.kind == SkinKind.EMBER) Shadow(c.accent.copy(alpha = .6f), Offset.Zero, 10f) else null,
    )
    val (prompt, placeholder) = when (skin.kind) {
        SkinKind.HUD -> "[ ›" to "SEARCH APPS_"
        SkinKind.TERMINAL -> "user@arc ~$" to ""
        SkinKind.RETRO -> "▸" to "SEARCH"
        SkinKind.MINIMAL -> "" to "Search"
        SkinKind.EMBER -> "✶" to "Search apps"
        SkinKind.FROST -> "❄" to "Search apps"
        SkinKind.DEPTH -> "≈" to "Search apps"
        SkinKind.DRIFT -> "~" to "search apps"
    }

    // Depth: a ripple ring blooms on every keystroke (one short animation per key, nothing while idle).
    val ripple = remember { Animatable(1f) }
    LaunchedEffect(query) {
        if (skin.kind == SkinKind.DEPTH && query.isNotEmpty()) {
            ripple.snapTo(0f); ripple.animateTo(1f, tween(520, easing = LinearEasing))
        }
    }
    // Terminal: a blinking block cursor after the text, only while the search is open.
    val blink = if (skin.kind == SkinKind.TERMINAL) {
        rememberInfiniteTransition(label = "cursor").animateFloat(
            1f, 0f, infiniteRepeatable(tween(530, easing = LinearEasing), RepeatMode.Reverse), label = "blink",
        )
    } else null
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }

    val pill = dev.arc.launcher.ui.theme.Shapes.pill
    val container = when (skin.kind) {
        SkinKind.HUD -> Modifier
            .then(if (glass) Modifier.liquidGlass(skin.chipShape, c, GlassLevel.Chip) else Modifier.background(skin.raised, skin.chipShape))
            .border(1.dp, c.accent.copy(alpha = .5f), skin.chipShape)
            .padding(horizontal = 16.dp, vertical = 2.dp)
        SkinKind.TERMINAL -> Modifier
            .then(if (glass) Modifier.liquidGlass(skin.cardShape, c, GlassLevel.Chip) else Modifier.background(skin.raised, skin.cardShape))
            .border(1.dp, c.accent.copy(alpha = .35f), skin.cardShape)
            .padding(horizontal = 12.dp, vertical = 2.dp)
        SkinKind.RETRO -> Modifier
            .drawBehind {
                // Pixel underline: a row of square dots.
                val y = size.height - 3.dp.toPx()
                var x = 0f
                while (x < size.width) {
                    drawRect(c.text, Offset(x, y), Size(3.dp.toPx(), 3.dp.toPx())); x += 6.dp.toPx()
                }
            }
            .padding(vertical = 2.dp)
        SkinKind.MINIMAL -> Modifier.padding(vertical = 2.dp)
        SkinKind.EMBER -> Modifier
            .then(if (glass) Modifier.liquidGlass(skin.chipShape, c, GlassLevel.Chip) else Modifier)
            .drawBehind {
                val y = size.height - 1.dp.toPx()
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, c.accent.copy(alpha = .35f)), startY = y - 14.dp.toPx(), endY = y),
                    topLeft = Offset(0f, y - 14.dp.toPx()), size = Size(size.width, 14.dp.toPx()),
                )
                drawLine(
                    Brush.horizontalGradient(listOf(Color.Transparent, c.accent, Color(0xFFFFC107), c.accent, Color.Transparent)),
                    Offset(0f, y), Offset(size.width, y), 2.dp.toPx(),
                )
            }
            .padding(horizontal = if (glass) 16.dp else 0.dp, vertical = 2.dp)
        SkinKind.FROST -> Modifier
            .then(if (glass) Modifier.liquidGlass(pill, c, GlassLevel.Chip, tint = Color.White) else Modifier.background(Color.White.copy(alpha = .10f), pill))
            .border(1.dp, Color.White.copy(alpha = .4f), pill)
            .padding(horizontal = 20.dp, vertical = 2.dp)
        SkinKind.DEPTH -> Modifier
            .then(if (glass) Modifier.liquidGlass(skin.cardShape, c, GlassLevel.Chip) else Modifier.background(c.accent.copy(alpha = .10f), skin.cardShape))
            .border(1.dp, c.accent.copy(alpha = .35f), skin.cardShape)
            .drawWithContent {
                drawContent()
                val p = ripple.value
                if (p < 1f) drawCircle(c.accent.copy(alpha = .45f * (1 - p)), size.height * (.3f + 2.2f * p), Offset(size.width * .15f, size.height / 2), style = Stroke(1.5.dp.toPx()))
            }
            .padding(horizontal = 18.dp, vertical = 2.dp)
        SkinKind.DRIFT -> Modifier
            .then(if (glass) Modifier.liquidGlass(pill, c, GlassLevel.Chip) else Modifier.background(skin.raised, pill))
            .border(1.dp, c.accent.copy(alpha = .2f), pill)
            .padding(horizontal = 20.dp, vertical = 2.dp)
    }

    // Fixed height (the clear button comes and goes without the bar or the list above it moving).
    Row(
        Modifier.fillMaxWidth().padding(vertical = Space.s).then(container).height(if (big) 60.dp else 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (prompt.isNotEmpty()) {
            HudText(prompt, color = c.accent, size = if (skin.kind == SkinKind.TERMINAL) 14.sp else 18.sp, weight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
        }
        Box(Modifier.weight(1f)) {
            if (query.isEmpty() && placeholder.isNotEmpty()) BasicText(placeholder, style = textStyle.copy(color = c.textDim, shadow = null))
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .then(
                        if (blink != null) Modifier.drawWithContent {
                            drawContent()
                            val l = layout
                            val x = if (l == null || query.isEmpty()) 0f else l.getHorizontalPosition(query.length, true)
                            drawRect(c.accent.copy(alpha = blink.value), Offset(x + 1.dp.toPx(), 2.dp.toPx()), Size(9.dp.toPx(), size.height - 4.dp.toPx()))
                        } else Modifier
                    ),
                singleLine = true,
                textStyle = textStyle,
                onTextLayout = { layout = it },
                cursorBrush = if (blink != null) SolidColor(Color.Transparent) else SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { onGo() }),
            )
        }
        Box(
            Modifier
                .size(Space.titleRow)
                .then(
                    if (query.isEmpty()) Modifier
                    else Modifier
                        .clip(dev.arc.launcher.ui.theme.Shapes.pill)
                        .clickable(role = Role.Button, onClickLabel = "Clear search") { onQuery(""); runCatching { focus.requestFocus() } }
                        .semantics { contentDescription = "Clear search" }
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (query.isNotEmpty()) {
                Image(rememberVectorPainter(Icons.Outlined.Close), null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(c.textDim))
            }
        }
        if (skin.kind == SkinKind.HUD) HudText("]", color = c.accent, size = 18.sp, weight = FontWeight.Bold)
    }
}

@Composable
private fun ResultRow(
    skin: Skin,
    app: AppInfo,
    query: String,
    best: Boolean,
    onLaunch: (AppInfo, Rect?) -> Unit,
    onLongPress: (AppInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalArc.current
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val label = remember(app.label, query, c.accent, skin.kind) {
        val q = query.trim()
        // lowercase() can change string length (e.g. 'İ'), so bound-check the match before slicing.
        val at = (if (q.isEmpty()) -1 else app.label.lowercase().indexOf(q.lowercase()))
            .takeIf { it + q.length <= app.label.length } ?: -1
        buildAnnotatedString {
            if (skin.kind == SkinKind.TERMINAL) withStyle(SpanStyle(color = c.textDim)) { append("› ") }
            if (at < 0) append(app.label) else {
                append(app.label.substring(0, at))
                withStyle(SpanStyle(color = c.accent, fontWeight = FontWeight.Bold)) {
                    append(app.label.substring(at, at + q.length))
                }
                append(app.label.substring(at + q.length))
            }
        }
    }
    val minimal = skin.kind == SkinKind.MINIMAL
    Row(
        modifier
            .fillMaxWidth()
            .height(if (minimal) 56.dp else Space.titleRow)
            .combinedClickable(
                onClick = {
                    val r = coords[0]?.boundsInRoot()
                    onLaunch(app, r?.let { Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) })
                },
                onLongClick = { onLongPress(app) },
            )
        ,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!minimal) {
            AppIconImage(app, RowLead, Modifier.onGloballyPositioned { coords[0] = it }, glow = if (best) .6f else 0f)
            Spacer(Modifier.width(Space.m))
        }
        BasicText(
            label,
            Modifier.weight(1f).then(if (minimal) Modifier.onGloballyPositioned { coords[0] = it } else Modifier),
            style = TextStyle(
                color = c.text,
                fontSize = if (minimal) 22.sp else 15.sp,
                fontFamily = skin.font,
                fontWeight = if (skin.kind == SkinKind.RETRO) FontWeight.Bold else if (minimal) FontWeight.Light else FontWeight.Normal,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (best) HudText(if (skin.kind == SkinKind.TERMINAL) "[enter]" else "⏎", Modifier.padding(end = Space.m), color = c.accent, size = 14.sp)
    }
}
