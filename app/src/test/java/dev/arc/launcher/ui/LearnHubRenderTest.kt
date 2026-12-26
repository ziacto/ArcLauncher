package dev.arc.launcher.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.data.learn.LearnCache
import dev.arc.launcher.data.learn.DownloadedPack
import dev.arc.launcher.data.learn.Interests
import dev.arc.launcher.data.learn.InterestsRepository
import dev.arc.launcher.data.learn.KiwixOpds
import dev.arc.launcher.data.learn.TopicPicks
import dev.arc.launcher.data.learn.WikiCard
import dev.arc.launcher.data.nearby.Conditions
import dev.arc.launcher.data.nearby.GeoArticle
import dev.arc.launcher.data.nearby.NearbyParse
import dev.arc.launcher.data.nearby.NearbyResult
import dev.arc.launcher.data.nearby.NewsEdition
import dev.arc.launcher.data.nearby.NewsResult
import dev.arc.launcher.data.nearby.PlaceCategory
import dev.arc.launcher.data.nearby.PlaceGroup
import dev.arc.launcher.data.learn.LearnParse
import dev.arc.launcher.data.learn.LearnRepository
import dev.arc.launcher.data.learn.LearnSettings
import dev.arc.launcher.data.learn.LearnSummarizer
import dev.arc.launcher.data.learn.LearnTransport
import dev.arc.launcher.data.learn.LearnError
import dev.arc.launcher.data.learn.LearnRepository.Companion.countryFactsFrom
import dev.arc.launcher.ui.learn.LearnHub
import dev.arc.launcher.ui.learn.LearnImages
import dev.arc.launcher.ui.learn.LearnNav
import dev.arc.launcher.ui.learn.LearnPreview
import dev.arc.launcher.ui.learn.LearnTab
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the Learn & Help hub from saved fixture responses (no network) and writes PNGs to
 * app/src/test/screenshots/learn for review; also checks the attribution and the AI-summary flow.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class LearnHubRenderTest {
    @get:Rule val compose = createComposeRule()

    private val shots = File("src/test/screenshots/learn").apply { mkdirs() }
    private val record = RoborazziOptions(taskType = RoborazziTaskType.Record)

    private fun res(name: String) = javaClass.classLoader!!.getResource("learn/$name")!!.readText()

    /** The tabs are lazy lists: off-screen rows aren't composed, so scroll the list to the text first, then find it. */
    private fun scrollTo(text: String, substring: Boolean = false, ignoreCase: Boolean = false) = compose.run {
        onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = substring, ignoreCase = ignoreCase))
        onNodeWithText(text, substring = substring, ignoreCase = ignoreCase)
    }

    private val offline = LearnTransport { _, _, _ -> throw LearnError("offline in tests") }

    private fun repo() = LearnRepository(LearnCache(File(RuntimeEnvironment.getApplication().cacheDir, "learn_test").apply { deleteRecursively() }), offline)

    private fun settings(lang: String = "en") = LearnSettings(ApplicationProvider.getApplicationContext()).apply { setLang(lang) }

    /** Fake "photos" so cards render with pictures: gradients primed into the memory cache under the fixture URLs. */
    private fun primeImages(vararg urls: String?) {
        urls.filterNotNull().forEachIndexed { i, u ->
            val bmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
            val colors = listOf(intArrayOf(0xFF233A5E.toInt(), 0xFFB98B4E.toInt()), intArrayOf(0xFF0B1A2C.toInt(), 0xFF6A3FA0.toInt()), intArrayOf(0xFF1E4D2B.toInt(), 0xFFD9C27A.toInt()))[i % 3]
            Canvas(bmp).drawRect(0f, 0f, 320f, 180f, Paint().apply { shader = LinearGradient(0f, 0f, 320f, 180f, colors[0], colors[1], Shader.TileMode.CLAMP) })
            LearnImages.prime(u, bmp.asImageBitmap())
        }
    }

    private fun preview(lang: String = "en"): LearnPreview {
        val en = LearnParse.feed(res("feed_en.json"), "en", "2026-12-24")
        val feed = if (lang == "ar") LearnRepository.merge(LearnParse.feed(res("feed_ar.json"), "ar", "2026-12-24"), en, "ar")!! else en
        val space = LearnParse.nasaSearch(res("nasa_search.json")).first()
        primeImages(feed.featured?.thumbUrl, feed.picture?.thumbUrl, space.imageUrl)
        return LearnPreview(
            feed = feed,
            space = space,
            search = listOf(LearnParse.summary(res("summary_en.json"), "en")!!) + LearnParse.search(res("search_en.json"), "en").drop(1),
            facts = countryFactsFrom(LearnParse.sparql(res("country_ae.json"))),
        )
    }

    private val fakeAi = LearnSummarizer(LearnCache(File(System.getProperty("java.io.tmpdir"), "learn_ai_${System.nanoTime()}")), { true }) { _, _ ->
        "Dubai is the biggest city in the United Arab Emirates. It sits on a creek by the Persian Gulf. About four million people live there, and most of them come from other countries."
    }

    private fun nres(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    /** "Now" for the fixtures: 2026-12-24 13:46 UTC. */
    private val fixtureNow = 1_798_120_000_000L

    private fun localPreview(base: LearnPreview): LearnPreview {
        val news = NearbyParse.rss(nres("nearby/gnews_search_ae_en.xml"))
        val lat = 25.2048; val lng = 55.2708
        val places = NearbyParse.sortAndCap(
            NearbyParse.overpass(nres("nearby/overpass_dubai.json"), lat, lng, "en", wanted = PlaceCategory.of(PlaceGroup.HELP)) +
                NearbyParse.overpass(nres("nearby/overpass_dubai_everyday.json"), lat, lng, "en", wanted = PlaceCategory.of(PlaceGroup.EVERYDAY)),
        )
        val cond = Conditions(
            NearbyParse.weather(nres("nearby/openmeteo_dubai.json"))!!.copy(maxFeelsC = 41.0),
            NearbyParse.air(nres("nearby/airquality_dubai.json")),
            NearbyParse.quakes(nres("nearby/usgs_4.5_day.json"), lat, lng).map { it.copy(timeMs = fixtureNow - 5 * 3_600_000L) },
            NearbyParse.prayer(nres("nearby/aladhan_dubai.json")),
            savedAt = fixtureNow - 12 * 60_000L,
        )
        val dubaiCard = LearnParse.summary(res("summary_en.json"), "en")!!
        val around = NearbyParse.geoSearch(nres("nearby/geosearch_dubai_en.json")).take(4).mapIndexed { i, (title, d, ll) ->
            GeoArticle(title, d, ll.first, ll.second, if (i == 0) dubaiCard else WikiCard(title, "", "Landmark in Dubai", pageUrl = "https://en.wikipedia.org/wiki/" + title.replace(' ', '_')))
        }
        primeImages(dubaiCard.thumbUrl)
        return base.copy(
            news = NewsResult(news.items, NewsEdition("en", "AE", "Headlines about United Arab Emirates"), fixtureNow - 20 * 60_000L),
            nearby = NearbyResult(places, fixtureNow - 3 * 60_000L),
            conditions = cond,
            around = around,
            now = fixtureNow,
            country = "AE",
        )
    }

    private fun rocketsPicks(): TopicPicks {
        val launches = InterestsRepository.parseLaunches(nres("interests/ll2_upcoming_list.json")).take(4)
        val news = NearbyParse.rss(nres("interests/gnews_search_rockets.xml"), 3).items
        val rocket = LearnParse.summary(nres("interests/wiki_summary_rocket.json"), "en")!!
        primeImages(rocket.thumbUrl)
        return TopicPicks("rockets", news, listOf(rocket), emptyList(), launches)
    }

    private fun show(tab: LearnTab, lang: String = "en", accent: Int = 0, ai: LearnSummarizer? = null, local: Boolean = false, tweak: (LearnPreview) -> LearnPreview = { it }) {
        val vm = freshViewModel(accent = accent)
        val p = tweak(preview(lang).let { if (local) localPreview(it) else it })
        val s = settings(lang)
        compose.setContent {
            ArcTestTheme(vm, accent) {
                LearnHub(visible = true, repo = repo(), settings = s, onClose = {}, summarizer = ai, initialTab = tab, preview = p)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
    }

    @Test fun todayEnglish() {
        show(LearnTab.TODAY)
        compose.onNodeWithText("Nativity (Christus)").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("From Wikipedia", substring = true).fetchSemanticsNodes().isNotEmpty())
        compose.onRoot().captureRoboImage(File(shots, "today_en.png").path, roborazziOptions = record)
    }

    @Test fun todayArabicWithEnglishFallback() {
        show(LearnTab.TODAY, lang = "ar", accent = 5)
        compose.onRoot().captureRoboImage(File(shots, "today_ar.png").path, roborazziOptions = record)
    }

    @Test fun searchWithAiSummary() {
        show(LearnTab.SEARCH, ai = fakeAi)
        compose.onAllNodesWithText("✦ AI SUMMARY")[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Dubai is the biggest city", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Summarised by AI from the article", substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "search_ai.png").path, roborazziOptions = record)
    }

    @Test fun noAiSummaryTapShowsConnectMessage() {
        show(LearnTab.SEARCH, ai = null)
        compose.onAllNodesWithText("✦ AI SUMMARY")[0].performClick()
        compose.onNodeWithText("AI summary uses AI. Connect your own AI key", substring = true).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("CONNECT").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun facts() {
        show(LearnTab.FACTS, accent = 9)
        compose.onNodeWithText("9,890,400").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "facts.png").path, roborazziOptions = record)
    }

    @Test fun offlineLibraryAndConfirm() {
        show(LearnTab.OFFLINE)
        compose.onRoot().captureRoboImage(File(shots, "offline.png").path, roborazziOptions = record)
        scrollTo("English · FULL Wikipedia (with pictures)").performClick()
        compose.onNodeWithText("DOWNLOAD PACK?").assertIsDisplayed()
        compose.onNodeWithText("about 119 GB").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "offline_confirm_full.png").path, roborazziOptions = record)
    }

    @Test fun newsTab() {
        show(LearnTab.NEWS, local = true, ai = fakeAi)
        assertTrue(compose.onAllNodesWithText("The Guardian", substring = true).fetchSemanticsNodes().isNotEmpty())
        compose.onRoot().captureRoboImage(File(shots, "news.png").path, roborazziOptions = record)
        compose.onAllNodesWithText("✦ AI SUMMARY")[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Summarised by AI from the headline", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage(File(shots, "news_ai.png").path, roborazziOptions = record)
    }

    @Test fun nearbyTab() {
        show(LearnTab.NEARBY, local = true)
        compose.onNodeWithText("UPDATE MY LOCATION").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "nearby.png").path, roborazziOptions = record)
        // The places list is lazy: bring the third card in and nudge the list so the fourth is composed.
        compose.onAllNodesWithText("DIRECTIONS")[2].performScrollTo()
        compose.onAllNodes(androidx.compose.ui.test.hasScrollToIndexAction())[0]
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, 400f) }
        compose.onAllNodesWithText("DIRECTIONS")[3].performScrollTo()
        compose.onRoot().captureRoboImage(File(shots, "nearby_places.png").path, roborazziOptions = record)
        scrollTo("CONDITIONS", substring = true, ignoreCase = true)
        compose.onRoot().captureRoboImage(File(shots, "nearby_conditions.png").path, roborazziOptions = record)
        scrollTo("EVERYDAY").performClick()
        compose.mainClock.advanceTimeBy(500)
        scrollTo("EVERYDAY")
        compose.onRoot().captureRoboImage(File(shots, "nearby_everyday.png").path, roborazziOptions = record)
        scrollTo("AROUND YOU", substring = true, ignoreCase = true)
        compose.onRoot().captureRoboImage(File(shots, "nearby_around.png").path, roborazziOptions = record)
    }

    @Test fun nearbyWithoutConsentShowsOnlyTheButton() {
        show(LearnTab.NEARBY, tweak = { it.copy(nearby = null, conditions = null) })
        compose.onNodeWithText("USE MY LOCATION").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("NEAREST", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        compose.onRoot().captureRoboImage(File(shots, "nearby_consent.png").path, roborazziOptions = record)
    }

    @Test fun forYouRockets() {
        val interests = Interests.settings(ApplicationProvider.getApplicationContext())
        interests.list.value.forEach { interests.unfollow(it) }
        interests.follow("rockets")
        try {
            show(LearnTab.TODAY, local = true, tweak = { it.copy(forYou = listOf(rocketsPicks())) })
            compose.onNodeWithText("✦ ROCKETS").assertIsDisplayed()
            compose.onNodeWithText("✦ NEXT LAUNCHES").assertIsDisplayed()
            compose.onRoot().captureRoboImage(File(shots, "foryou_rockets.png").path, roborazziOptions = record)
            compose.onNodeWithText("Rocket", useUnmergedTree = true).performScrollTo()
            compose.onRoot().captureRoboImage(File(shots, "foryou_rockets_more.png").path, roborazziOptions = record)
        } finally {
            interests.unfollow("rockets")
        }
    }

    @Test fun todaySkeletonWhileLoading() {
        show(LearnTab.TODAY, tweak = { it.copy(feed = null, space = null, loading = true) })
        compose.onNodeWithContentDescription("Loading today's page").assertExists()
        compose.onRoot().captureRoboImage(File(shots, "today_skeleton.png").path, roborazziOptions = record)
    }

    @Test fun browseAllPacks() {
        show(LearnTab.OFFLINE, tweak = {
            it.copy(
                catalog = KiwixOpds.entries(nres("learn/kiwix_entries_ara_wikipedia.xml")),
                languages = KiwixOpds.languages(nres("learn/kiwix_languages.xml")),
                downloads = listOf(DownloadedPack(7, "العربية · Top articles (mini) (238 MB)", "wikipedia_ar_top_mini.zim", 8, 238L shl 20, 238L shl 20)),
            )
        })
        compose.onNodeWithText("YOUR PACKS", substring = true, ignoreCase = true).assertExists()
        compose.onRoot().captureRoboImage(File(shots, "offline_packs.png").path, roborazziOptions = record)
        scrollTo("⌕ BROWSE ALL PACKS · ANY LANGUAGE").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("< 100 MB").assertExists()
        compose.onRoot().captureRoboImage(File(shots, "offline_browse.png").path, roborazziOptions = record)
        compose.onNodeWithText("ANY SIZE").performScrollTo().performClick()
        compose.onAllNodesWithText("SMALLEST FIRST", substring = true, ignoreCase = true)[0].performScrollTo()
        compose.onRoot().captureRoboImage(File(shots, "offline_browse_list.png").path, roborazziOptions = record)
    }

    @Test fun sources() {
        show(LearnTab.SOURCES)
        compose.onRoot().captureRoboImage(File(shots, "sources.png").path, roborazziOptions = record)
    }

    /** The dial's new "Learn and explore" wedge opens the hub. */
    @Test fun arcDialHasLearnWedge() {
        LearnNav.close()
        val vm = freshViewModel(layout = 0)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onRoot().captureRoboImage(File(shots, "home_arc_dial.png").path, roborazziOptions = record)
        compose.onNodeWithContentDescription("Learn and explore").performClick()
        assertTrue(LearnNav.open.value)
        LearnNav.close()
    }

    private fun homeHasLearnEntry(layout: Int, name: String) {
        val vm = freshViewModel(layout = layout)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onRoot().captureRoboImage(File(shots, "home_$name.png").path, roborazziOptions = record)
        compose.onNodeWithContentDescription("Learn and explore").assertExists()
    }

    @Test fun bubbleHasLearnEntry() = homeHasLearnEntry(1, "bubble")
    @Test fun terminalHasLearnEntry() = homeHasLearnEntry(4, "terminal")
    @Test fun orbitHasLearnEntry() = homeHasLearnEntry(5, "orbit")
    @Test fun retroHasLearnEntry() = homeHasLearnEntry(6, "retro")
    @Test fun dotMatrixHasLearnEntry() = homeHasLearnEntry(7, "dotmatrix")
}
