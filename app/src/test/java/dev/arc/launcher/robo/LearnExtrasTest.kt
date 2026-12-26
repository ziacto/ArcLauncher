package dev.arc.launcher.robo

import androidx.test.core.app.ApplicationProvider
import dev.arc.launcher.data.learn.CatalogPage
import dev.arc.launcher.data.learn.InterestSettings
import dev.arc.launcher.data.learn.InterestsRepository
import dev.arc.launcher.data.learn.KiwixCatalog
import dev.arc.launcher.data.learn.KiwixOpds
import dev.arc.launcher.data.learn.LearnCache
import dev.arc.launcher.data.learn.LearnError
import dev.arc.launcher.data.learn.LearnParse
import dev.arc.launcher.data.learn.LearnPrefetch
import dev.arc.launcher.data.learn.LearnRepository
import dev.arc.launcher.data.learn.LearnSettings
import dev.arc.launcher.data.learn.LearnSource
import dev.arc.launcher.data.learn.LearnTransport
import dev.arc.launcher.data.learn.OfflineLibrary
import dev.arc.launcher.data.learn.PrefetchDecision
import dev.arc.launcher.data.learn.PrefetchEnv
import dev.arc.launcher.data.learn.SizeFilter
import dev.arc.launcher.data.nearby.NearbyRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Background prefetch decisions, "For you" interests, and the Kiwix catalogue, from captured fixtures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LearnExtrasTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun res(path: String) = javaClass.classLoader!!.getResource(path)!!.readText()

    private val day = LocalDate.of(2026, 12, 24)
    private var now = 1_798_120_000_000L

    private inner class Fixtures : LearnTransport {
        val calls = mutableListOf<String>()
        var offline = false
        override fun get(url: String, accept: String, maxBytes: Int): ByteArray {
            calls += url
            if (offline) throw LearnError("offline")
            return when {
                url.contains("/feed/v1/wikipedia/en/") -> res("learn/feed_en.json").toByteArray()
                url.contains("planetary/apod") -> throw LearnError("HTTP 503", 503)
                url.contains("images-api.nasa.gov") -> res("learn/nasa_search.json").toByteArray()
                url.contains("news.google.com/rss/search") -> res("interests/gnews_search_rockets.xml").toByteArray()
                url.contains("/search/title") -> res("interests/wiki_search_rockets.json").toByteArray()
                url.contains("/page/summary/") -> res("interests/wiki_summary_rocket.json").toByteArray()
                url.contains("ll.thespacedevs.com") -> res("interests/ll2_upcoming_list.json").toByteArray()
                url.contains("/catalog/v2/languages") -> res("learn/kiwix_languages.xml").toByteArray()
                url.contains("/catalog/v2/categories") -> res("learn/kiwix_categories.xml").toByteArray()
                url.contains("/catalog/v2/entries") -> res("learn/kiwix_entries_ara_wikipedia.xml").toByteArray()
                url.contains("upload.wikimedia.org") || url.contains("thumb.wikimedia.org") || url.contains("images-assets.nasa.gov") -> ByteArray(2048) { 1 }
                else -> throw LearnError("HTTP 404", 404)
            }
        }
    }

    private fun learn(t: LearnTransport) = LearnRepository(LearnCache(tmp.newFolder(), clock = { now }), t, { now }, { day })

    // ---------------------------------------------------------------- prefetch

    private fun env(online: Boolean = true, metered: Boolean = false, roaming: Boolean = false, powerSave: Boolean = false, wifiOnly: Boolean = false, today: String = "2026-12-24") =
        PrefetchEnv(now, today, online, metered, roaming, powerSave, wifiOnly)

    @Test fun prefetchDecisions() {
        val h = 60L * 60 * 1000
        assertEquals(PrefetchDecision.RUN, LearnPrefetch.decide(env(), 0, ""))
        assertEquals(PrefetchDecision.SKIP_RECENT, LearnPrefetch.decide(env(), now - 2 * h, "2026-12-24"))
        assertEquals("6 h later", PrefetchDecision.RUN, LearnPrefetch.decide(env(), now - 6 * h, "2026-12-24"))
        assertEquals("new day", PrefetchDecision.RUN, LearnPrefetch.decide(env(), now - 2 * h, "2026-12-23"))
        assertEquals("new day but just ran", PrefetchDecision.SKIP_RECENT, LearnPrefetch.decide(env(), now - 10 * 60 * 1000, "2026-12-23"))
        assertEquals(PrefetchDecision.SKIP_OFFLINE, LearnPrefetch.decide(env(online = false), 0, ""))
        assertEquals(PrefetchDecision.SKIP_BATTERY_SAVER, LearnPrefetch.decide(env(powerSave = true), 0, ""))
        assertEquals("default: small prefetch on mobile data is fine", PrefetchDecision.RUN, LearnPrefetch.decide(env(metered = true), 0, ""))
        assertEquals(PrefetchDecision.SKIP_METERED, LearnPrefetch.decide(env(metered = true, wifiOnly = true), 0, ""))
        assertEquals(PrefetchDecision.SKIP_METERED, LearnPrefetch.decide(env(roaming = true, wifiOnly = true), 0, ""))
        assertEquals("clock went back", PrefetchDecision.RUN, LearnPrefetch.decide(env(), now + h, "2026-12-24"))
    }

    @Test fun prefetchFillsTheCacheSoTodayOpensFromIt() = runBlocking {
        val t = Fixtures(); val repo = learn(t)
        val sources = setOf(LearnSource.FEATURED, LearnSource.PICTURE, LearnSource.MOST_READ)
        val fetched = LearnPrefetch.run(repo, "en", sources)
        val feed = repo.cachedToday("en")!!
        val thumbs = LearnPrefetch.thumbnailsFor(feed, sources, null)
        assertEquals(thumbs.size, fetched)
        assertTrue(thumbs.all { repo.hasImage(it) })
        val n = t.calls.size
        assertEquals("second run is free", 0, LearnPrefetch.run(repo, "en", sources))
        assertEquals(n, t.calls.size)
        assertTrue("budget: only on-screen thumbnails", thumbs.size <= 5)
    }

    @Test fun settingsDefaults() {
        val s = LearnSettings(ApplicationProvider.getApplicationContext())
        assertTrue(s.newsOn.value)
        assertFalse("prefetch allowed on any network by default", s.prefetchWifiOnly.value)
        assertTrue(s.prayerOn.value)
    }

    // ---------------------------------------------------------------- interests

    @Test fun interestsAreOptInCappedAndDeduplicated() {
        val s = InterestSettings(ApplicationProvider.getApplicationContext())
        assertTrue("nothing followed by default", s.list.value.isEmpty())
        assertTrue(s.follow("  rockets "))
        assertTrue(s.follow("Rockets"))
        assertEquals(listOf("rockets"), s.list.value)
        listOf("AI", "Cooking", "Cars", "Football").forEach { assertTrue(s.follow(it)) }
        assertFalse("max ${InterestSettings.MAX}", s.follow("Space"))
        s.unfollow("ROCKETS")
        assertFalse(s.isFollowing("rockets"))
        assertFalse(s.follow(" "))
    }

    @Test fun dailyRotationDoesNotRepeat() {
        val all = listOf("A", "B", "C", "D")
        assertEquals(listOf("A", "B"), InterestsRepository.pickDaily(all, emptySet(), 2))
        assertEquals(listOf("C", "D"), InterestsRepository.pickDaily(all, setOf("A", "B"), 2))
        assertEquals(listOf("D", "A"), InterestsRepository.pickDaily(all, setOf("A", "B", "C"), 2))
    }

    @Test fun launchLibraryParses() {
        val l = InterestsRepository.parseLaunches(res("interests/ll2_upcoming_list.json"))
        assertEquals(5, l.size)
        assertEquals("Long March 2C", l.first().rocket)
        assertEquals("Unknown Payload", l.first().mission)
        assertEquals("Go", l.first().status)
        assertEquals(l.map { it.netMs }.sorted(), l.map { it.netMs })
        assertTrue(l.first().imageUrl!!.startsWith("https://thespacedevs-prod.nyc3.digitaloceanspaces.com/"))
        assertEquals("T-2d 0h", InterestsRepository.countdown(now + 2 * 86_400_000L + 60_000, now))
        assertEquals("T-3h 05m", InterestsRepository.countdown(now + (3 * 60 + 5) * 60_000L + 1_000, now))
        assertTrue(InterestsRepository.isSpace("Rockets") && InterestsRepository.isLaunches("rockets"))
        assertFalse(InterestsRepository.isSpace("Cooking"))
    }

    @Test fun rocketsPicksComeFromEverySourceAndAreCachedForTheDay() = runBlocking {
        val t = Fixtures()
        val lr = learn(t)
        val nr = NearbyRepository(LearnCache(tmp.newFolder(), clock = { now }), t, { now }, { day })
        val cache = LearnCache(tmp.newFolder(), clock = { now })
        val ir = InterestsRepository(lr, nr, cache, t, { now - 3 * 86_400_000L }, { day })
        val settings = InterestSettings(ApplicationProvider.getApplicationContext()).apply { follow("rockets") }
        val p = ir.picks("rockets", "AE", "en", settings)
        assertEquals(InterestsRepository.NEWS_PER_TOPIC, p.news.size)
        assertTrue(p.news.first().title.isNotBlank())
        assertEquals(2, p.articles.size)
        assertTrue("no disambiguation pages", p.articles.none { it.title.contains("disambiguation") })
        assertTrue(p.images.isNotEmpty())
        assertEquals(InterestsRepository.LAUNCHES_SHOWN, p.launches.size)
        assertTrue(t.calls.any { it.contains("news.google.com/rss/search?q=rockets%20%28space%20OR%20launch%20OR%20NASA%29%20when%3A2d&hl=en-AE&gl=AE&ceid=AE%3Aen") })
        assertTrue(settings.shown("rockets").containsAll(p.articles.map { it.title }))
        val n = t.calls.size
        ir.picks("rockets", "AE", "en", settings)
        assertEquals("cached for the day", n, t.calls.size)
        assertEquals(p.news.map { it.title }, ir.cached("rockets", "en")!!.news.map { it.title })
    }

    // ---------------------------------------------------------------- Kiwix catalogue

    @Test fun catalogueEntriesParse() {
        val page = KiwixOpds.entries(res("learn/kiwix_entries_ara_wikipedia.xml"))
        assertEquals(33, page.total)
        assertEquals(8, page.entries.size)
        val e = page.entries.first()
        assertEquals("wikipedia_ar_all", e.name)
        assertEquals(listOf("ara"), e.langs)
        assertEquals("wikipedia", e.category)
        assertTrue(e.flavour in setOf("maxi", "nopic", "mini"))
        assertTrue(e.bytes > 1_000_000_000L)
        assertTrue(e.url.startsWith("https://lb.download.kiwix.org/zim/wikipedia/") && e.url.endsWith(".zim"))
        assertEquals(10, e.date.length)
        val pack = e.toPack()
        assertEquals(e.url, pack.url)
        assertEquals("ar", pack.lang)
        assertTrue(pack.full)
        val sorted = KiwixOpds.arrange(page.entries, SizeFilter.UNDER_1GB)
        assertTrue(sorted.isNotEmpty() && sorted.all { it.bytes <= SizeFilter.UNDER_1GB.maxBytes })
        assertEquals(sorted.map { it.bytes }.sorted(), sorted.map { it.bytes })
        assertEquals(page.entries.size, KiwixOpds.arrange(page.entries, SizeFilter.ANY).size)
    }

    @Test fun catalogueLanguagesAndCategories() {
        val langs = KiwixOpds.languages(res("learn/kiwix_languages.xml"))
        val ara = langs.first { it.code3 == "ara" }
        assertEquals("العربية", ara.nativeName)
        assertEquals("Arabic", ara.englishName)
        assertEquals("Urdu", langs.first { it.code3 == "urd" }.englishName)
        assertEquals("ar", KiwixOpds.iso2("ara")); assertEquals("ara", KiwixOpds.iso3("ar")); assertEquals("urd", KiwixOpds.iso3("ur"))
        val cats = KiwixOpds.categories(res("learn/kiwix_categories.xml"))
        assertTrue(cats.containsAll(listOf("wikipedia", "wiktionary", "wikivoyage", "gutenberg", "ted", "stack_exchange", "other")))
        assertEquals(
            "https://opds.library.kiwix.org/catalog/v2/entries?count=60&start=60&lang=urd&category=wikipedia&q=medicine",
            KiwixOpds.entriesUrl("urd", "wikipedia", "medicine", 60),
        )
        assertFalse("filters are validated", KiwixOpds.entriesUrl("x&y=1", "a b", null, 0).contains("&y="))
    }

    @Test fun catalogueIsCachedADayAndSmall() = runBlocking {
        val t = Fixtures()
        val cache = LearnCache(tmp.newFolder(), KiwixCatalog.CACHE_BYTES) { now }
        val k = KiwixCatalog(cache, t) { now }
        val p: CatalogPage = k.page("ara", "wikipedia", null)
        assertEquals(8, p.entries.size)
        k.page("ara", "wikipedia", null); k.languages(); k.languages(); k.categories()
        assertEquals(3, t.calls.size)
        now += 25 * 60 * 60 * 1000
        t.offline = true
        assertEquals("offline: last saved page", 8, k.page("ara", "wikipedia", null).entries.size)
        assertTrue(cache.sizeBytes() < KiwixCatalog.CACHE_BYTES)
    }

    @Test fun recommendedPacksFollowTheCountry() {
        val langs = OfflineLibrary.recommended("en", "AE").map { it.lang }.toSet()
        assertTrue(langs.containsAll(listOf("en", "ar", "ur", "hi")))
        assertEquals(setOf("en"), OfflineLibrary.recommended("en", "GB").map { it.lang }.toSet())
    }

    @Test fun feedFixtureStillParses() { assertTrue(LearnParse.feed(res("learn/feed_en.json"), "en", day.toString()).featured != null) }
}
