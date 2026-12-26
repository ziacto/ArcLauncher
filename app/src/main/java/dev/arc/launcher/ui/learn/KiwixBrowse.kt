@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.learn

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.learn.CatalogEntry
import dev.arc.launcher.data.learn.CatalogLanguage
import dev.arc.launcher.data.learn.DownloadedPack
import dev.arc.launcher.data.learn.KiwixCatalog
import dev.arc.launcher.data.learn.KiwixOpds
import dev.arc.launcher.data.learn.LearnSettings
import dev.arc.launcher.data.learn.OfflineLibrary
import dev.arc.launcher.data.learn.SizeFilter
import dev.arc.launcher.data.learn.ZimPack
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Space
import kotlinx.coroutines.launch
import java.util.Locale

private val CATEGORY_CHOICES = listOf("wikipedia", "wiktionary", "wikivoyage", "wikibooks", "wikisource", "gutenberg", "ted", "stack_exchange", "other")

/**
 * "Browse all" packs from Kiwix's catalogue: language (searchable, native names), category and size filters, sorted
 * smallest first. Pages of 60 load on demand; every download still goes through the confirm sheet.
 */
@Composable
internal fun KiwixBrowse(catalog: KiwixCatalog?, settings: LearnSettings, preview: LearnPreview?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val langPref by settings.lang.collectAsState()
    var lang3 by rememberSaveable { mutableStateOf<String?>(KiwixOpds.iso3(settings.effectiveLang())) }
    var category by rememberSaveable { mutableStateOf<String?>("wikipedia") }
    var size by rememberSaveable { mutableStateOf(SizeFilter.UNDER_1GB) }
    var query by rememberSaveable { mutableStateOf("") }
    var langSearch by rememberSaveable { mutableStateOf("") }
    var pickingLang by remember { mutableStateOf(false) }
    var languages by remember { mutableStateOf(preview?.languages.orEmpty()) }
    var entries by remember { mutableStateOf(preview?.catalog?.entries.orEmpty()) }
    var total by remember { mutableStateOf(preview?.catalog?.total ?: 0) }
    var loaded by remember { mutableStateOf(preview?.catalog?.entries?.size ?: 0) }
    var status by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<ZimPack?>(null) }
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    @Suppress("UNUSED_VARIABLE") val unused = langPref

    if (preview == null && catalog != null) {
        LaunchedEffect(Unit) { languages = runCatching { catalog.languages() }.getOrDefault(emptyList()) }
        LaunchedEffect(lang3, category, reload) {
            status = "Loading the catalogue…"
            runCatching { catalog.page(lang3, category, query.ifBlank { null }, 0) }
                .onSuccess { entries = it.entries; total = it.total; loaded = it.entries.size; status = null }
                .onFailure { status = "Couldn't load the catalogue (${it.message}). Check your connection." }
        }
    }
    fun more() {
        if (catalog == null || preview != null) return
        scope.launch {
            runCatching { catalog.page(lang3, category, query.ifBlank { null }, loaded) }
                .onSuccess { entries = entries + it.entries; loaded += it.entries.size }
                .onFailure { status = "Couldn't load more (${it.message})." }
        }
    }

    // Sorted/filtered once per catalogue page or size change, not on every recomposition.
    val shown = remember(entries, size) { KiwixOpds.arrange(entries, size) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xl)) {
            item("filters", "filters") {
                HudText("‹ OFFLINE LIBRARY", Modifier.clickable(role = Role.Button, onClick = onBack).padding(vertical = Space.s), color = c.accent, size = 12.sp)
                SectionLabel("BROWSE ALL PACKS")
                Field(query, "Search packs (e.g. medicine, chemistry)", imeAction = ImeAction.Search, onGo = { reload++ }) { query = it }

                SectionLabel("LANGUAGE")
                val current = languages.firstOrNull { it.code3 == lang3 }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    HudChip(current?.let { "${it.nativeName} · ${it.count}" } ?: lang3?.let { KiwixOpds.iso2(it).uppercase(Locale.ROOT) } ?: "ALL LANGUAGES", selected = true) { pickingLang = !pickingLang }
                    if (lang3 != null) HudChip("ALL LANGUAGES", selected = false) { lang3 = null; pickingLang = false }
                }
                if (pickingLang) {
                    Spacer(Modifier.padding(top = Space.s))
                    Field(langSearch, "Find a language") { langSearch = it }
                    val q = langSearch.trim().lowercase(Locale.ROOT)
                    FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        languages.filter { q.isEmpty() || it.englishName.lowercase(Locale.ROOT).contains(q) || it.nativeName.lowercase().contains(q) || it.code3 == q }
                            .take(if (q.isEmpty()) 30 else 60)
                            .forEach { l -> HudChip(languageLabel(l), selected = l.code3 == lang3) { lang3 = l.code3; pickingLang = false } }
                    }
                }

                SectionLabel("CATEGORY")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    HudChip("ALL", selected = category == null) { category = null }
                    CATEGORY_CHOICES.forEach { cat -> HudChip(cat.replace('_', ' ').uppercase(Locale.ROOT), selected = category == cat) { category = cat } }
                }
                SectionLabel("SIZE")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    SizeFilter.entries.forEach { s -> HudChip(s.label.uppercase(Locale.ROOT), selected = size == s) { size = s } }
                }
                status?.let { Body(it) }
                SectionLabel("PACKS · SMALLEST FIRST · ${shown.size} OF $loaded LOADED" + if (total > loaded) " ($total IN ALL)" else "")
                if (shown.isEmpty() && status == null) Body("No packs match. Try a bigger size or another category.")
            }
            itemsIndexed(shown, key = { i, _ -> "pack:$i" }, contentType = { _, _ -> "pack" }) { _, e -> CatalogRow(e) { confirm = e.toPack() } }
            item("more", "more") {
                if (total > loaded) HudChip("LOAD MORE (${total - loaded} LEFT)", Modifier.padding(top = Space.s)) { more() }
                Body("Catalogue from library.kiwix.org. Packs are free; check each one's licence on its page.")
            }
        }
        confirm?.let { p ->
            DownloadConfirm(p, settings, freeBytes = preview?.freeBytes ?: remember { OfflineLibrary.freeBytes() }, onDismiss = { confirm = null }) { wifiOnly ->
                val id = OfflineLibrary.enqueue(ctx, p, wifiOnly)
                toast(ctx, if (id != null) "Downloading ${p.title}" + (if (wifiOnly) " on Wi-Fi" else "") else "Couldn't start the download")
                confirm = null
            }
        }
    }
}

private fun languageLabel(l: CatalogLanguage) = if (l.nativeName != l.englishName) "${l.nativeName} · ${l.englishName}" else l.englishName

@Composable
private fun CatalogRow(e: CatalogEntry, onPick: () -> Unit) {
    val c = LocalArc.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Download ${e.title}", onClick = onPick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(
                e.title + if (e.flavourLabel.isNotBlank()) " · ${e.flavourLabel}" else "",
                style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            BasicText(e.summary, style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            HudText(
                listOf(e.langs.joinToString(", ") { OfflineLibrary.languageName(KiwixOpds.iso2(it)) }, e.category, e.date).filter { it.isNotBlank() }.joinToString("  ·  "),
                color = c.textDim, size = 10.sp, spacing = .3.sp,
            )
        }
        Spacer(Modifier.width(Space.s))
        HudText(OfflineLibrary.formatBytes(e.bytes), color = if (e.bytes >= 5L shl 30) c.danger.copy(alpha = .9f) else c.accent, size = 12.sp, weight = FontWeight.Bold)
        HudText("  ↓", color = c.textDim, size = 12.sp)
    }
}

/** A downloaded (or downloading) pack with Open in Kiwix and Delete. */
@Composable
internal fun DownloadedRow(d: DownloadedPack, onOpen: () -> Unit, onDelete: () -> Unit) {
    val c = LocalArc.current
    var confirmDelete by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            BasicText(d.title.ifBlank { d.fileName }, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
            HudText(d.statusLabel + if (d.total > 0) " · ${OfflineLibrary.formatBytes(d.total)}" else "", color = if (d.failed) c.danger else c.textDim, size = 11.sp)
        }
        if (d.complete) HudChip("OPEN") { onOpen() }
        Spacer(Modifier.width(Space.s))
        HudChip(if (confirmDelete) "SURE?" else if (d.complete) "DELETE" else "CANCEL", color = c.danger) {
            if (confirmDelete) onDelete() else confirmDelete = true
        }
    }
}
