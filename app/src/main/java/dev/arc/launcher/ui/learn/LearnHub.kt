@file:OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package dev.arc.launcher.ui.learn

import dev.arc.launcher.ui.theme.pageEdgeFade
import androidx.compose.runtime.withFrameNanos
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.ai.SecureStore
import dev.arc.launcher.data.learn.Attribution
import dev.arc.launcher.data.learn.DailyFeed
import dev.arc.launcher.data.learn.Fact
import dev.arc.launcher.data.learn.Kiwix
import dev.arc.launcher.data.learn.Learn
import dev.arc.launcher.data.learn.LearnRepository
import dev.arc.launcher.data.learn.LearnSettings
import dev.arc.launcher.data.learn.LearnSummarizer
import dev.arc.launcher.data.learn.LearnSource
import dev.arc.launcher.data.learn.OfflineLibrary
import dev.arc.launcher.data.learn.OfflineDownloads
import dev.arc.launcher.data.learn.SpacePhoto
import dev.arc.launcher.data.learn.WikiCard
import dev.arc.launcher.data.learn.WikidataProperty
import dev.arc.launcher.data.learn.ZimPack
import dev.arc.launcher.data.learn.CatalogLanguage
import dev.arc.launcher.data.learn.CatalogPage
import dev.arc.launcher.data.learn.DownloadedPack
import dev.arc.launcher.data.learn.InterestSettings
import dev.arc.launcher.data.learn.Interests
import dev.arc.launcher.data.learn.InterestsRepository
import dev.arc.launcher.data.learn.KiwixCatalog
import dev.arc.launcher.data.learn.TopicPicks
import dev.arc.launcher.data.nearby.Conditions
import dev.arc.launcher.data.nearby.Nearby
import dev.arc.launcher.data.nearby.NearbyRepository
import dev.arc.launcher.data.nearby.NearbyResult
import dev.arc.launcher.data.nearby.NewsResult
import dev.arc.launcher.data.voice.VoiceHooks
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.ToggleRow
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.Mono
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.skinScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/** Opens the hub from anywhere in the UI (home button, search row, later Andy's tools). */
object LearnNav {
    val open = MutableStateFlow(false)
    /** Pre-filled Search tab query; consumed when the hub opens. */
    val query = MutableStateFlow("")

    /** Tab to show when the hub opens (consumed). */
    val tab = MutableStateFlow<LearnTab?>(null)

    fun open(query: String = "") {
        this.query.value = query.trim()
        open.value = true
    }

    fun open(tab: LearnTab) {
        this.tab.value = tab
        open.value = true
    }

    fun close() { open.value = false }
}

/** The hub as ArcApp hosts it: one line in the overlay stack. */
@Composable
fun LearnHubHost() {
    val ctx = LocalContext.current
    val open by LearnNav.open.collectAsState()
    val query by LearnNav.query.collectAsState()
    val navTab by LearnNav.tab.collectAsState()
    val skin = currentSkin()
    // The enter/exit animation lives here so the repositories (prefs, caches, HTTP) are first created when the hub is
    // actually opened, not at launcher start.
    AnimatedVisibility(open, enter = skin.enter(), exit = skin.exit()) {
        LearnHub(
            visible = true,
            repo = remember { Learn.get(ctx) },
            settings = remember { Learn.settings(ctx) },
            summarizer = remember { Learn.summarizer(ctx) },
            initialQuery = query,
            initialTab = navTab ?: LearnTab.TODAY,
            onClose = { LearnNav.close(); LearnNav.tab.value = null },
            nearby = remember { Nearby.get(ctx) },
            interests = remember { Interests.get(ctx) },
            catalog = remember { KiwixCatalog.get(ctx) },
        )
    }
}

enum class LearnTab(val label: String) {
    TODAY("TODAY"), NEWS("NEWS"), NEARBY("NEARBY"), SEARCH("SEARCH"), FACTS("FACTS"), OFFLINE("OFFLINE"), SOURCES("SOURCES")
}

/** Full-screen "Learn & Help" hub: Today, Search, Facts, Offline library (Kiwix) and source settings. */
@Composable
fun LearnHub(
    visible: Boolean,
    repo: LearnRepository,
    settings: LearnSettings,
    onClose: () -> Unit,
    summarizer: LearnSummarizer? = null,
    initialQuery: String = "",
    initialTab: LearnTab = LearnTab.TODAY,
    /** Tests pass a fixed feed so the screen renders without network. */
    preview: LearnPreview? = null,
    nearby: NearbyRepository? = null,
    interests: InterestsRepository? = null,
    catalog: KiwixCatalog? = null,
) {
    val skin = currentSkin()
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
        BackHandler(enabled = visible, onBack = onClose)
        SkinScope(skin) {
          val langPref by settings.lang.collectAsState()
          // One PackageManager lookup per hub, off the main thread, instead of one per tab and per card footer.
          val hubCtx = LocalContext.current
          val kiwixInstalled by produceState(preview?.kiwixInstalled ?: false, preview) {
              if (preview == null) value = withContext(Dispatchers.IO) { Kiwix.isInstalled(hubCtx) }
          }
          CompositionLocalProvider(
              LocalSummarizer provides summarizer?.takeIf { it.isAvailable() },
              LocalLearnLang provides remember(langPref) { settings.effectiveLang() },
              LocalKiwixInstalled provides kiwixInstalled,
          ) {
            var tab by rememberSaveable { mutableStateOf(if (initialQuery.isNotBlank()) LearnTab.SEARCH else initialTab) }
            LaunchedEffect(initialQuery) { if (initialQuery.isNotBlank()) tab = LearnTab.SEARCH }
            LaunchedEffect(initialTab) { if (initialTab != LearnTab.TODAY) tab = initialTab }
            val newsOn by settings.newsOn.collectAsState()
            val ctx = LocalContext.current
            val interestSettings = remember { Interests.settings(ctx) }
            val followed by interestSettings.list.collectAsState()
            Box(
                Modifier.fillMaxSize().skinScreen(skin).pointerInput(Unit) { detectTapGestures { } },
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
                        .padding(horizontal = Space.gutter),
                ) {
                    SkinTitle("Learn & Help", Modifier.padding(top = Space.screenTop), onClick = onClose)
                    val tabScroll = rememberScrollState()
                    Row(
                        Modifier.fillMaxWidth().horizontalEdgeFade(tabScroll, 24.dp).horizontalScroll(tabScroll).padding(vertical = Space.s),
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        LearnTab.entries.filter { it != LearnTab.NEWS || newsOn }.forEach { t ->
                            // The selected tab scrolls into view (e.g. SOURCES opened from a deep link).
                            val into = remember { BringIntoViewRequester() }
                            if (tab == t) LaunchedEffect(t) { into.bringIntoView() }
                            HudChip(t.label, Modifier.bringIntoViewRequester(into), selected = tab == t) { tab = t }
                        }
                    }
                    // Small "For you" card on top of the other tabs (Today shows the full section).
                    if (followed.isNotEmpty() && tab != LearnTab.TODAY) ForYouTopCard(followed) { tab = LearnTab.TODAY }
                    // The header and tabs land on the first frame of the enter animation; the tab's content (feeds,
                    // cards, images) composes on the next one, so opening the hub never stalls on one long frame.
                    var contentReady by remember { mutableStateOf(preview != null) }
                    if (!contentReady) LaunchedEffect(Unit) { withFrameNanos { }; contentReady = true }
                    Box(Modifier.weight(1f)) {
                        if (contentReady) when (tab) {
                            LearnTab.TODAY -> TodayTab(repo, settings, preview, interests, interestSettings)
                            LearnTab.NEWS -> if (newsOn) NewsTab(nearby, settings, preview) else TodayTab(repo, settings, preview, interests, interestSettings)
                            LearnTab.NEARBY -> NearbyPanel(nearby, settings, preview)
                            LearnTab.SEARCH -> SearchTab(repo, settings, initialQuery, preview)
                            LearnTab.FACTS -> FactsTab(repo, settings, preview)
                            LearnTab.OFFLINE -> OfflineTab(settings, preview, catalog)
                            LearnTab.SOURCES -> SourcesTab(repo, settings, interestSettings)
                        }
                    }
                }
            }
          }
        }
    }
}

internal val LocalSummarizer = staticCompositionLocalOf<LearnSummarizer?> { null }
internal val LocalLearnLang = staticCompositionLocalOf { "en" }
/** Whether the Kiwix app is installed: looked up once per hub (see [LearnHub]). */
internal val LocalKiwixInstalled = staticCompositionLocalOf { false }

/** Fades [width] at whichever horizontal edge of a scrolling row still has content beyond it. */
private fun Modifier.horizontalEdgeFade(scroll: ScrollState, width: Dp) = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val w = width.toPx()
        if (scroll.value > 0) drawRect(
            Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = 0f, endX = w),
            size = Size(w, size.height), blendMode = BlendMode.DstIn,
        )
        if (scroll.value < scroll.maxValue) drawRect(
            Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = size.width - w, endX = size.width),
            topLeft = Offset(size.width - w, 0f), size = Size(w, size.height), blendMode = BlendMode.DstIn,
        )
    }

/** Fixed content for screenshots/tests: skips the network entirely. */
data class LearnPreview(
    val feed: DailyFeed? = null,
    val space: SpacePhoto? = null,
    val search: List<WikiCard> = emptyList(),
    val facts: List<Fact> = emptyList(),
    val kiwixInstalled: Boolean = false,
    val freeBytes: Long = 64L * 1024 * 1024 * 1024,
    val news: NewsResult? = null,
    val nearby: NearbyResult? = null,
    val conditions: Conditions? = null,
    val forYou: List<TopicPicks>? = null,
    val catalog: CatalogPage? = null,
    val languages: List<CatalogLanguage> = emptyList(),
    val downloads: List<DownloadedPack> = emptyList(),
    /** "Now" for ages and countdowns in screenshots. */
    val now: Long? = null,
    /** Today renders its loading skeleton (feed stays null). */
    val loading: Boolean = false,
    val country: String = "AE",
    val around: List<dev.arc.launcher.data.nearby.GeoArticle> = emptyList(),
    val markets: dev.arc.launcher.data.markets.MarketsSnapshot? = null,
)

// ------------------------------------------------------------------------------------------------ Today

@Composable
private fun TodayTab(
    repo: LearnRepository,
    settings: LearnSettings,
    preview: LearnPreview?,
    interests: InterestsRepository? = null,
    interestSettings: InterestSettings? = null,
) {
    val c = LocalArc.current
    val sources by settings.sources.collectAsState()
    val langPref by settings.lang.collectAsState()
    val lang = remember(langPref) { settings.effectiveLang() }
    // The saved feed is a file read plus JSON parse: done off the main thread, the skeleton standing in meanwhile.
    val cachedFeed by produceState<Result<DailyFeed?>?>(preview?.let { Result.success(it.feed) }, lang) {
        if (preview == null) value = withContext(Dispatchers.IO) { runCatching { repo.cachedToday(lang) } }
    }
    var feed by remember(lang) { mutableStateOf(preview?.feed) }
    var space by remember { mutableStateOf(preview?.space) }
    var status by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var loading by remember(lang) { mutableStateOf(preview?.loading ?: true) }

    if (preview == null) cachedFeed?.let { cached ->
        // Cache first (the background prefetch usually filled it), then a refresh that the repository rate-limits.
        // A skeleton stands in while nothing is saved yet.
        LaunchedEffect(lang, refreshTick) {
            if (feed == null) feed = cached.getOrNull()
            loading = feed == null
            val r = repo.today(lang, force = refreshTick > 0)
            loading = false
            r.feed?.let { feed = it }
            status = when {
                r.feed == null -> "Offline, and nothing saved yet. Connect once and today's page stays readable offline."
                r.stale -> "Showing the saved copy (${r.feed.date})" + (r.error?.let { ". $it" } ?: "")
                else -> null
            }
        }
    }
    if (preview == null) LaunchedEffect(LearnSource.SPACE in sources, refreshTick) {
        if (LearnSource.SPACE in sources) space = repo.spacePhoto(force = refreshTick > 0) ?: space
    }

    val marketsOn by settings.marketsOn.collectAsState()
    val f = feed
    // Lazy so only the cards on screen are composed (and their images decoded); keys keep card state across refreshes.
    LazyColumn(Modifier.fillMaxSize().pageEdgeFade(), contentPadding = PaddingValues(bottom = Space.xl)) {
        item("date", "head") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HudText(
                    (f?.date ?: java.time.LocalDate.now().toString()) + "  ·  " + OfflineLibrary.languageName(lang).uppercase(Locale.ROOT),
                    Modifier.weight(1f), color = c.textDim, size = 11.sp,
                )
                HudText(
                    "↻ REFRESH",
                    Modifier.clickable(role = Role.Button) { refreshTick++ }.padding(Space.s),
                    color = c.accent, size = 11.sp,
                )
            }
        }
        status?.let { item("status", "body") { Body(it) } }
        if (marketsOn) item("markets", "markets") {
            if (preview == null) dev.arc.launcher.ui.markets.MarketsCard(Modifier.padding(top = Space.s))
            else preview.markets?.let { dev.arc.launcher.ui.markets.MarketsCard(Modifier.padding(top = Space.s), preview = it) }
        }
        if (interestSettings != null) item("foryou", "foryou") { ForYouSection(repo, interests, interestSettings, settings, preview) }
        if (f == null && loading) item("skeleton", "skeleton") { TodaySkeleton() }
        if (f != null) {
            if (LearnSource.FEATURED in sources) f.featured?.let { a ->
                item("featured", "card") {
                    SectionLabel("FEATURED ARTICLE" + fallbackTag(a.lang, lang))
                    WikiCardView(a, repo, bigImage = true)
                }
            }
            if (LearnSource.PICTURE in sources) f.picture?.let { p ->
                item("picture", "card") {
                    SectionLabel("PICTURE OF THE DAY")
                    LearnCard(
                        title = p.title,
                        body = p.caption,
                        imageUrl = p.thumbUrl,
                        repo = repo,
                        attribution = p.attribution,
                        speech = listOf(p.title, p.caption).filter { it.isNotBlank() }.joinToString(". "),
                        openUrl = p.filePage,
                        bigImage = true,
                    )
                }
            }
        }
        if (LearnSource.SPACE in sources) space?.let { s ->
            item("space", "card") {
                SectionLabel("SPACE PHOTO")
                LearnCard(
                    title = s.title,
                    body = s.description,
                    imageUrl = s.imageUrl,
                    repo = repo,
                    attribution = s.attribution,
                    speech = s.speech,
                    openUrl = s.pageUrl,
                    bigImage = true,
                    maxBodyLines = 5,
                )
            }
        }
        if (f != null) {
            if (LearnSource.ON_THIS_DAY in sources && f.onThisDay.isNotEmpty()) {
                item("otd", "label") { SectionLabel("ON THIS DAY" + fallbackTag(f.onThisDay.first().lang, lang)) }
                itemsIndexed(f.onThisDay.take(5), key = { i, _ -> "otd:$i" }, contentType = { _, _ -> "compact" }) { _, e ->
                    LearnCard(
                        title = e.year?.toString() ?: "",
                        body = e.text,
                        imageUrl = null,
                        repo = repo,
                        attribution = Attribution.wikipedia(e.page?.pageUrl),
                        speech = e.speech,
                        openUrl = e.page?.pageUrl,
                        compact = true,
                        aiCard = e.page,
                    )
                }
            }
            if (LearnSource.DID_YOU_KNOW in sources && f.didYouKnow.isNotEmpty()) {
                item("dyk", "label") { SectionLabel("DID YOU KNOW" + fallbackTag(f.didYouKnow.first().lang, lang)) }
                itemsIndexed(f.didYouKnow.take(4), key = { i, _ -> "dyk:$i" }, contentType = { _, _ -> "compact" }) { _, d ->
                    LearnCard(
                        title = "", body = d.text, imageUrl = null, repo = repo,
                        attribution = Attribution.wikipedia(d.page?.pageUrl ?: "https://${d.lang}.wikipedia.org/wiki/Main_Page"),
                        speech = d.text.removePrefix("...").removePrefix("…").trim().let { "Did you know $it" },
                        openUrl = d.page?.pageUrl, compact = true,
                    )
                }
            }
            if (LearnSource.NEWS in sources && f.news.isNotEmpty()) {
                item("news", "label") { SectionLabel("IN THE NEWS" + fallbackTag(f.news.first().lang, lang)) }
                itemsIndexed(f.news.take(3), key = { i, _ -> "news:$i" }, contentType = { _, _ -> "compact" }) { _, n ->
                    LearnCard(
                        title = "", body = n.text, imageUrl = null, repo = repo,
                        attribution = Attribution.wikipedia(n.page?.pageUrl), speech = n.text, openUrl = n.page?.pageUrl, compact = true, aiCard = n.page,
                    )
                }
            }
            if (LearnSource.MOST_READ in sources && f.mostRead.isNotEmpty()) {
                item("most", "label") { SectionLabel("MOST READ") }
                itemsIndexed(f.mostRead.take(3), key = { i, _ -> "most:$i" }, contentType = { _, _ -> "card" }) { _, card -> WikiCardView(card, repo) }
            }
        }
    }
}

internal fun fallbackTag(cardLang: String, wanted: String) = if (cardLang != wanted) " · ${cardLang.uppercase(Locale.ROOT)}" else ""

// ------------------------------------------------------------------------------------------------ Search

@Composable
private fun SearchTab(repo: LearnRepository, settings: LearnSettings, initialQuery: String, preview: LearnPreview?) {
    val ctx = LocalContext.current
    val langPref by settings.lang.collectAsState()
    val lang = remember(langPref) { settings.effectiveLang() }
    var query by rememberSaveable(initialQuery) { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf(preview?.search.orEmpty()) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val kiwix = LocalKiwixInstalled.current

    fun search() {
        val q = query.trim()
        if (q.isEmpty() || preview != null) return
        status = "Searching…"
        scope.launch {
            results = runCatching { repo.wikiSearch(q, lang) }.getOrElse { e ->
                status = "Couldn't reach Wikipedia (${e.message}). " + if (kiwix) "Try the offline search in Kiwix." else ""
                return@launch
            }
            status = if (results.isEmpty()) "No articles found." else null
        }
    }
    LaunchedEffect(initialQuery) { if (initialQuery.isNotBlank()) search() }

    LazyColumn(Modifier.fillMaxSize().pageEdgeFade(), contentPadding = PaddingValues(bottom = Space.xl)) {
        item("field", "field") {
            Field(query, "Search Wikipedia", imeAction = ImeAction.Search, onGo = { search() }) { query = it }
            Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip("⌕ SEARCH") { search() }
                if (kiwix) HudChip("OFFLINE IN KIWIX") { if (query.isNotBlank()) Kiwix.search(ctx, query.trim()) else Kiwix.openApp(ctx) }
            }
            status?.let { Body(it) }
        }
        itemsIndexed(results, key = { i, r -> "r:$i:${r.title}" }, contentType = { _, _ -> "card" }) { _, r ->
            Spacer(Modifier.height(Space.gap))
            WikiCardView(r, repo)
        }
    }
}

// ------------------------------------------------------------------------------------------------ Facts

private val FACT_COUNTRIES = listOf("AE", "SA", "EG", "PK", "IN", "GB", "US", "FR", "DE")

@Composable
private fun FactsTab(repo: LearnRepository, settings: LearnSettings, preview: LearnPreview?) {
    val c = LocalArc.current
    val langPref by settings.lang.collectAsState()
    val lang = remember(langPref) { settings.effectiveLang() }
    val countries = remember { (listOf(Learn.deviceCountry()).filter { it.isNotBlank() } + FACT_COUNTRIES).distinct() }
    var country by rememberSaveable { mutableStateOf(countries.first()) }
    var facts by remember { mutableStateOf(preview?.facts.orEmpty()) }
    var status by remember { mutableStateOf<String?>(null) }
    var subject by rememberSaveable { mutableStateOf("") }
    var askProp by remember { mutableStateOf(WikidataProperty.POPULATION) }
    var answer by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    if (preview == null) LaunchedEffect(country, lang) {
        status = "Loading…"
        facts = repo.countryFacts(country, lang)
        status = if (facts.isEmpty()) "Couldn't load facts (offline?)." else null
    }

    Column(Modifier.fillMaxSize().pageEdgeFade().verticalScroll(rememberScrollState()).padding(bottom = Space.xl)) {
        SectionLabel("COUNTRY")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            countries.forEach { cc ->
                HudChip(flagOf(cc) + " " + cc, selected = cc == country) { country = cc }
            }
        }
        status?.let { Body(it) }
        if (facts.isNotEmpty()) {
            Spacer(Modifier.height(Space.gap))
            CardFrame {
                facts.forEach { f ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                        // A gap before the value; long labels ("OFFICIAL LANGUAGE") wrap instead of running into it.
                        HudText(f.label.uppercase(Locale.ROOT), Modifier.width(130.dp).padding(end = Space.s), color = c.textDim, size = 11.sp, maxLines = 2)
                        BasicText(f.value, Modifier.weight(1f), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp))
                    }
                }
                CardFooter(
                    Attribution("From Wikidata", "CC0", "https://www.wikidata.org"),
                    speech = facts.joinToString(". ") { it.speech },
                    openUrl = null,
                )
            }
        }

        SectionLabel("ASK A FACT")
        Field(subject, "A place, person or thing", imeAction = ImeAction.Search, onGo = {}) { subject = it }
        FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            listOf(WikidataProperty.POPULATION, WikidataProperty.CAPITAL, WikidataProperty.AREA, WikidataProperty.ELEVATION, WikidataProperty.BIRTH_DATE, WikidataProperty.INCEPTION)
                .forEach { p -> HudChip(p.label.uppercase(Locale.ROOT), selected = p == askProp) { askProp = p } }
        }
        HudChip("LOOK UP", Modifier.padding(top = Space.s)) {
            if (subject.isBlank() || preview != null) return@HudChip
            answer = "…"
            scope.launch {
                val v = repo.wikidataFact(subject, askProp, lang)
                answer = if (v.isEmpty()) "No answer found on Wikidata." else "${askProp.label} of ${subject.trim()}: ${v.joinToString(", ")}"
            }
        }
        answer?.let { a ->
            Body(a)
            if (a != "…") ReadAloudChip(a)
        }
    }
}

internal fun flagOf(cc: String): String =
    if (cc.length != 2) "" else String(Character.toChars(0x1F1E6 + (cc[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (cc[1] - 'A')))

// ------------------------------------------------------------------------------------------------ Offline library

@Composable
private fun OfflineTab(settings: LearnSettings, preview: LearnPreview?, catalog: KiwixCatalog? = null) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val langPref by settings.lang.collectAsState()
    val lang = remember(langPref) { settings.effectiveLang() }
    val installed = LocalKiwixInstalled.current
    var confirm by remember { mutableStateOf<ZimPack?>(null) }
    var browsing by rememberSaveable { mutableStateOf(false) }
    // Telephony and DownloadManager queries run off the main thread; the lists fill in a frame later.
    val country by produceState(preview?.country ?: "", preview) {
        if (preview == null) value = withContext(Dispatchers.IO) { Nearby.country(ctx) }
    }
    var downloadsTick by remember { mutableIntStateOf(0) }
    val downloads by produceState(preview?.downloads ?: emptyList(), downloadsTick) {
        if (preview == null) value = withContext(Dispatchers.IO) { runCatching { OfflineDownloads.list(ctx) }.getOrDefault(emptyList()) }
    }
    val recommended = remember(lang, country) { OfflineLibrary.recommended(lang, country) }
    val full = remember(lang) { OfflineLibrary.full(lang) }

    if (browsing) {
        KiwixBrowse(catalog, settings, preview, onBack = { browsing = false; downloadsTick++ })
        return
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().pageEdgeFade(), contentPadding = PaddingValues(bottom = Space.xl)) {
            item("intro", "intro") {
                Body(
                    "Read Wikipedia with no connection using the free Kiwix app. Nothing downloads unless you pick a pack below " +
                        "and confirm. Packs are saved in Downloads, where Kiwix finds them."
                )
                // Read downloaded packs right here; the Kiwix app stays optional (full-text search, its own library).
                SectionLabel("READ OFFLINE IN ANDY")
                HudChip("OPEN ANDY'S OFFLINE READER", Modifier.fillMaxWidth(), icon = dev.arc.launcher.ui.theme.ArcIcons.MenuBook) { dev.arc.launcher.ui.zim.ZimNav.show() }
                Body("Open any pack you downloaded and search it by title, with Read aloud and AI summary. No Kiwix app needed.")
                SectionLabel("KIWIX APP")
                if (installed) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        HudChip("OPEN KIWIX") { Kiwix.openApp(ctx) }
                        HudChip("GET PACKS IN KIWIX") { Kiwix.openApp(ctx) }
                    }
                    Body("In Kiwix, the Online library tab lists every pack and downloads inside the app.")
                } else {
                    Body("Kiwix isn't installed. It's free and open source (GPL-3.0), made by the Kiwix project.")
                    Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        HudChip("INSTALL KIWIX") { Kiwix.install(ctx) }
                        HudChip("F-DROID") { Kiwix.installFromFdroid(ctx) }
                    }
                }
            }

            if (downloads.isNotEmpty()) {
                item("yours", "label") { SectionLabel("YOUR PACKS") }
                items(downloads, key = { "dl:${it.id}" }, contentType = { "download" }) { d ->
                    // Open in Andy's own reader; it finds packs Andy downloaded without extra permissions.
                    DownloadedRow(d, onOpen = { dev.arc.launcher.ui.zim.ZimNav.show() }) {
                        OfflineDownloads.delete(ctx, d.id); downloadsTick++
                    }
                }
            }

            item("recommended", "label") { SectionLabel("RECOMMENDED PACKS") }
            itemsIndexed(recommended, key = { i, _ -> "rec:$i" }, contentType = { _, _ -> "pack" }) { _, p -> PackRow(p) { confirm = p } }
            item("browse", "browse") {
                HudChip("⌕ BROWSE ALL PACKS · ANY LANGUAGE", Modifier.padding(top = Space.s)) { browsing = true }
                Body("Every Kiwix pack: Wikipedia, Wiktionary, Wikivoyage, books, TED, Stack Exchange and more, in hundreds of languages.")

                SectionLabel("FULL WIKIPEDIA")
                Body("The complete encyclopedia. Very large: check your free space first.")
            }
            itemsIndexed(full, key = { i, _ -> "full:$i" }, contentType = { _, _ -> "pack" }) { _, p -> PackRow(p) { confirm = p } }

            item("all", "link") {
                HudText(
                    "All packs on download.kiwix.org ↗",
                    Modifier.padding(top = Space.l).clickable { Kiwix.openUrl(ctx, Kiwix.CATALOG_URL) }.padding(vertical = Space.s),
                    color = c.accent, size = 12.sp,
                )
            }
        }
        confirm?.let { p ->
            DownloadConfirm(p, settings, freeBytes = preview?.freeBytes ?: remember { OfflineLibrary.freeBytes() }, onDismiss = { confirm = null }) { wifiOnly ->
                val id = OfflineLibrary.enqueue(ctx, p, wifiOnly)
                toast(ctx, if (id != null) "Downloading ${p.title}" + (if (wifiOnly) " on Wi-Fi" else "") else "Opening the download link")
                confirm = null
            }
        }
    }
}

@Composable
internal fun PackRow(p: ZimPack, onPick: () -> Unit) {
    val c = LocalArc.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Download ${p.title}", onClick = onPick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(p.title, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium))
            BasicText(p.blurb, style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp))
        }
        Spacer(Modifier.width(Space.s))
        HudText("~" + p.sizeLabel, color = if (p.full) c.danger.copy(alpha = .9f) else c.accent, size = 12.sp, weight = FontWeight.Bold)
        HudText("  ↓", color = c.textDim, size = 12.sp)
    }
}

@Composable
internal fun DownloadConfirm(p: ZimPack, settings: LearnSettings, freeBytes: Long, onDismiss: () -> Unit, onConfirm: (Boolean) -> Unit) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    val wifiPref by settings.wifiOnly.collectAsState()
    var wifiOnly by remember { mutableStateOf(wifiPref) }
    val fits = OfflineLibrary.fits(p, freeBytes)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = .6f)).pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().background(skin?.panel ?: c.bg, Shapes.m).border(1.dp, c.accent.copy(alpha = .6f), Shapes.m)
                .pointerInput(Unit) { detectTapGestures { } }.padding(Space.sheet),
        ) {
            HudText("DOWNLOAD PACK?", color = c.accent, size = 12.sp, weight = FontWeight.Bold)
            BasicText(p.title, Modifier.padding(top = Space.s), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Medium))
            Body(p.blurb)
            Spacer(Modifier.height(Space.s))
            KeyValue("Size", "about ${p.sizeLabel}")
            KeyValue("Free on phone", OfflineLibrary.formatBytes(freeBytes))
            KeyValue("Saved to", "Downloads/${p.name}.zim")
            if (!fits) Body("Not enough free space for this pack (keeps 1 GB spare).", color = c.danger)
            if (p.full) Body("This is a full Wikipedia. It can take many hours and uses a lot of data.", color = c.danger)
            ToggleRow("Wi-Fi only", "Pause on mobile data (recommended)", wifiOnly) { on -> wifiOnly = on; settings.setWifiOnly(on) }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                if (fits) HudChip("DOWNLOAD ~${p.sizeLabel}") { onConfirm(wifiOnly) }
                HudChip("CANCEL", selected = false) { onDismiss() }
            }
        }
    }
}

@Composable
internal fun KeyValue(k: String, v: String) {
    val c = LocalArc.current
    Row(Modifier.padding(vertical = 2.dp)) {
        HudText(k.uppercase(Locale.ROOT), Modifier.width(120.dp), color = c.textDim, size = 11.sp)
        BasicText(v, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 13.sp))
    }
}

// ------------------------------------------------------------------------------------------------ Sources

private val LANG_CHOICES = listOf("", "en", "ar", "fr", "es", "de", "ur", "hi", "fa", "tr", "id", "ru", "zh")

@Composable
private fun SourcesTab(repo: LearnRepository, settings: LearnSettings, interests: InterestSettings? = null) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val sources by settings.sources.collectAsState()
    val lang by settings.lang.collectAsState()
    // Keystore (SecureStore) and the cache directory walk are slow: both resolve off the main thread.
    val secure by produceState<SecureStore?>(null) { value = withContext(Dispatchers.IO) { runCatching { SecureStore(ctx) }.getOrNull() } }
    var keyDraft by remember { mutableStateOf("") }
    var masked by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(secure) {
        masked = withContext(Dispatchers.IO) { runCatching { secure?.getNamed(Learn.NASA_KEY_SLOT)?.let(SecureStore::mask) }.getOrNull() }
    }
    var cacheTick by remember { mutableIntStateOf(0) }
    val cacheBytes by produceState(0L, cacheTick) { value = withContext(Dispatchers.IO) { runCatching { repo.cacheBytes() }.getOrDefault(0L) } }
    val newsOn by settings.newsOn.collectAsState()
    val prefetchWifi by settings.prefetchWifiOnly.collectAsState()
    val prayerOn by settings.prayerOn.collectAsState()
    val marketsOn by settings.marketsOn.collectAsState()

    LazyColumn(Modifier.fillMaxSize().pageEdgeFade(), contentPadding = PaddingValues(bottom = Space.xl)) {
        item("show", "label") { SectionLabel("SHOW ON TODAY") }
        items(LearnSource.entries, key = { "src:${it.name}" }, contentType = { "toggle" }) { s ->
            ToggleRow(s.title, s.subtitle, s in sources) { on -> settings.setSource(s, on) }
        }
        if (interests != null) item("interests", "interests") { InterestsManager(interests) }
        item("local", "toggles") {
            SectionLabel("LOCAL")
            ToggleRow("News tab", "Top headlines for your country from Google News (headline, source and link only)", newsOn) { settings.setNewsOn(it) }
            ToggleRow("Markets card", "Gold, silver and exchange rates on Today (small, indicative)", marketsOn) { settings.setMarketsOn(it) }
            ToggleRow("Prayer times", "In Nearby's conditions strip, only after you share your location", prayerOn) { settings.setPrayerOn(it) }
            ToggleRow("Wi-Fi only for prefetch", "Today refreshes in the background (~350 KB). On: never on mobile data or roaming", prefetchWifi) { settings.setPrefetchWifiOnly(it) }
        }
        item("language", "chips") {
            SectionLabel("LANGUAGE")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                LANG_CHOICES.forEach { code ->
                    HudChip(if (code.isEmpty()) "AUTO" else code.uppercase(Locale.ROOT), selected = lang == code) { settings.setLang(code) }
                }
            }
            Body("Sections Wikipedia doesn't publish in your language are shown in English.")
        }
        item("nasa", "nasa") {
            SectionLabel("NASA KEY (OPTIONAL)")
            Body("The space photo uses NASA's shared demo key, which is often busy. A free personal key from api.nasa.gov makes it reliable.")
            masked?.let { Body("Saved: $it  (encrypted on this phone)") }
            Field(keyDraft, if (masked == null) "Paste your NASA API key" else "Paste a new key", type = KeyboardType.Password, secret = true) { keyDraft = it }
            Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip("SAVE KEY") {
                    runCatching { secure?.putNamed(Learn.NASA_KEY_SLOT, keyDraft) }
                    keyDraft = ""
                    masked = runCatching { secure?.getNamed(Learn.NASA_KEY_SLOT)?.let(SecureStore::mask) }.getOrNull()
                }
                if (masked != null) HudChip("REMOVE", color = c.danger) {
                    secure?.clearNamed(Learn.NASA_KEY_SLOT)
                    masked = null
                }
                HudChip("GET A KEY ↗") { openLink(ctx, "https://api.nasa.gov/") }
            }
        }
        item("storage", "storage") {
            SectionLabel("STORAGE")
            Body("Saved pages and pictures: ${OfflineLibrary.formatBytes(cacheBytes)} of 5 MB max. Older days are removed automatically.")
            HudChip("CLEAR SAVED PAGES", Modifier.padding(top = Space.s), color = c.danger) {
                repo.clearCache()
                cacheTick++
            }
            Body("Sources: Wikipedia & Wikimedia Commons (CC BY-SA and per-file licences), Wikidata (CC0), NASA (public domain unless credited). " +
                "News: Google News RSS (personal, non-commercial use; links open the publisher). Nearby: © OpenStreetMap contributors (ODbL). " +
                "Conditions: Open-Meteo (CC BY 4.0), USGS (public domain), Aladhan. Launches: Launch Library 2 by The Space Devs.")
        }
    }
}

// ------------------------------------------------------------------------------------------------ cards

@Composable
private fun WikiCardView(card: WikiCard, repo: LearnRepository, bigImage: Boolean = false) {
    LearnCard(
        title = card.title,
        body = card.extract.ifBlank { card.description },
        imageUrl = card.thumbUrl,
        repo = repo,
        attribution = card.attribution,
        speech = card.speech,
        openUrl = card.pageUrl,
        bigImage = bigImage,
        kiwixTitle = card.title,
        aiCard = card,
    )
}

@Composable
internal fun CardFrame(content: @Composable () -> Unit) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    val shape = skin?.cardShape ?: Shapes.m
    Column(
        Modifier.fillMaxWidth().background(skin?.raised ?: c.surface, shape)
            .border(skin?.borderWidth ?: 1.dp, (skin?.border ?: c.textDim.copy(alpha = .4f)), shape)
            .padding(Space.m),
    ) { content() }
}

/** One hub card: optional picture, title, text, credit line, Read aloud and Open. */
@Composable
fun LearnCard(
    title: String,
    body: String,
    imageUrl: String?,
    repo: LearnRepository,
    attribution: Attribution,
    speech: String,
    openUrl: String?,
    bigImage: Boolean = false,
    compact: Boolean = false,
    maxBodyLines: Int = if (compact) 6 else 8,
    kiwixTitle: String? = null,
    /** Wikipedia article this card shows; enables "AI summary" when an AI is configured. */
    aiCard: WikiCard? = null,
) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    val summarizer = LocalSummarizer.current.takeIf { aiCard != null && aiCard.extract.isNotBlank() }
    val lang = LocalLearnLang.current
    var summary by remember(aiCard, lang) { mutableStateOf<String?>(null) }
    // The saved summary is a cache-file read: looked up off the main thread.
    if (aiCard != null && summarizer != null) LaunchedEffect(aiCard, lang) {
        if (summary == null) summary = withContext(Dispatchers.IO) { runCatching { summarizer.cached(aiCard, lang) }.getOrNull() }
    }
    var summarizing by remember(aiCard) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    // No AI connected: the summary chip stays, and a tap explains why it needs one (see AiConnect).
    val aiLocked = summarizer == null && aiCard != null && aiCard.extract.isNotBlank() && remember { !dev.arc.launcher.ui.AiConnect.isConnected(ctx) }
    var askConnect by remember(aiCard) { mutableStateOf(false) }
    val connectAi = dev.arc.launcher.ui.rememberConnectAi()
    Box(Modifier.padding(bottom = if (compact) Space.s else 0.dp)) {
        CardFrame {
            if (imageUrl != null && bigImage) {
                LearnImage(imageUrl, repo, title, skin?.cardShape ?: Shapes.s, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Spacer(Modifier.height(Space.m))
            }
            Row {
                Column(Modifier.weight(1f)) {
                    if (title.isNotBlank()) {
                        BasicText(
                            title,
                            style = TextStyle(fontFamily = skin?.font ?: Sans, color = if (compact) c.accent else c.text, fontSize = if (compact) 14.sp else 17.sp, fontWeight = FontWeight.Medium),
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (body.isNotBlank()) {
                        // With an AI summary the article text folds to three lines; MORE unfolds it.
                        var expanded by remember(aiCard) { mutableStateOf(false) }
                        val folded = summary != null && !expanded
                        BasicText(
                            body,
                            Modifier.padding(top = if (title.isNotBlank()) 4.dp else 0.dp).animateContentSize(),
                            style = TextStyle(fontFamily = Sans, color = c.text.copy(alpha = .85f), fontSize = 14.sp, lineHeight = 20.sp),
                            maxLines = if (folded) 3 else maxBodyLines, overflow = TextOverflow.Ellipsis,
                        )
                        if (summary != null) HudText(
                            if (expanded) "LESS" else "MORE",
                            Modifier.clickable(role = Role.Button) { expanded = !expanded }.padding(top = 4.dp, bottom = 2.dp),
                            color = c.accent, size = 11.sp,
                        )
                    }
                }
                if (imageUrl != null && !bigImage) {
                    Spacer(Modifier.width(Space.m))
                    LearnImage(imageUrl, repo, title, Shapes.s, Modifier.size(64.dp))
                }
            }
            summary?.let { s ->
                Column(
                    Modifier.padding(top = Space.m).fillMaxWidth()
                        .background(c.accent.copy(alpha = .07f), Shapes.s).border(1.dp, c.accent.copy(alpha = .35f), Shapes.s)
                        .padding(Space.m),
                ) {
                    HudText("✦ AI SUMMARY", color = c.accent, size = 11.sp, weight = FontWeight.Bold)
                    BasicText(s, Modifier.padding(top = 4.dp), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, lineHeight = 20.sp))
                    // The source credit itself is shown once, in the footer.
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        BasicText("Summarised by AI from the article", Modifier.weight(1f), style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 11.sp))
                        dev.arc.launcher.ui.muse.ReportAnswerAction(s, dev.arc.launcher.data.ai.ReportSource.LEARN, question = title)
                    }
                }
            }
            if (askConnect) dev.arc.launcher.ui.AiNeededNotice(dev.arc.launcher.ui.AiConnect.SUMMARY, onConnect = connectAi)
            CardFooter(attribution, summary ?: speech, openUrl, kiwixTitle) {
                if (aiLocked && summary == null) HudChip("✦ AI SUMMARY", color = c.textDim) { askConnect = true }
                if (summarizer != null && aiCard != null && summary == null) {
                    HudChip(if (summarizing) "✦ SUMMARISING…" else "✦ AI SUMMARY") {
                        if (summarizing) return@HudChip
                        summarizing = true
                        scope.launch {
                            summary = runCatching { summarizer.summarize(aiCard, lang) }
                                .onFailure { toast(ctx, "AI summary failed: ${it.message ?: "unknown error"}") }
                                .getOrNull()
                            summarizing = false
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CardFooter(attribution: Attribution, speech: String, openUrl: String?, kiwixTitle: String? = null, extra: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val kiwix = kiwixTitle != null && LocalKiwixInstalled.current
    BasicText(
        attribution.line + if (attribution.url != null) " ↗" else "",
        Modifier.padding(top = Space.s)
            .then(if (attribution.url != null) Modifier.clickable { openLink(ctx, attribution.url) } else Modifier)
            .semantics { contentDescription = "Credit: ${attribution.line}" },
        style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 11.sp),
        maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        extra()
        ReadAloudChip(speech)
        if (openUrl != null) HudChip("↗ OPEN") { openLink(ctx, openUrl) }
        if (kiwix && kiwixTitle != null) HudChip("KIWIX") { Kiwix.search(ctx, kiwixTitle) }
    }
}

@Composable
internal fun ReadAloudChip(text: String) {
    val ctx = LocalContext.current
    HudChip("READ ALOUD", icon = dev.arc.launcher.ui.theme.ArcIcons.Campaign) {
        val muse = VoiceHooks.muse
        if (muse != null) muse.say(text.take(1200)) else toast(ctx, "Voice isn't ready yet")
    }
}

// ------------------------------------------------------------------------------------------------ bits

@Composable
internal fun Body(text: String, color: Color? = null) {
    BasicText(text, Modifier.padding(top = Space.s), style = TextStyle(fontFamily = Sans, color = color ?: LocalArc.current.textDim, fontSize = 13.sp, lineHeight = 18.sp))
}

@Composable
internal fun Field(
    value: String,
    hint: String,
    type: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onGo: () -> Unit = {},
    onChange: (String) -> Unit,
) {
    val c = LocalArc.current
    Box(Modifier.fillMaxWidth().border(1.dp, c.textDim.copy(alpha = .5f), Shapes.s).padding(horizontal = Space.l, vertical = Space.m)) {
        if (value.isEmpty()) HudText(hint, color = c.textDim, size = 14.sp)
        BasicTextField(
            value, onChange,
            singleLine = true,
            textStyle = TextStyle(color = c.text, fontSize = 15.sp, fontFamily = if (secret) Mono else Sans),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = imeAction, autoCorrectEnabled = !secret),
            keyboardActions = KeyboardActions(onAny = { onGo() }),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
        )
    }
}

internal fun openLink(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { toast(ctx, "No browser to open the link") }
}

internal fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

// ------------------------------------------------------------------------------------------------ home button

/** The "i" Learn button beside Andy's orb on layouts whose quick actions live there. */
@Composable
fun LearnButton(modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 44.dp) {
    val c = LocalArc.current
    val info = rememberVectorPainter(Icons.Outlined.Info)
    Box(
        modifier
            .size(size)
            .background(c.bg.copy(alpha = .55f), CircleShape)
            .border(1.dp, c.accent.copy(alpha = .7f), CircleShape)
            .clickable(onClickLabel = "Open Learn and explore") { LearnNav.open() }
            .semantics { contentDescription = "Learn and explore"; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(info, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(c.accent))
    }
}
