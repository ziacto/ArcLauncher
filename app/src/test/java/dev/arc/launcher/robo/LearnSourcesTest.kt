package dev.arc.launcher.robo

import dev.arc.launcher.data.learn.Attribution
import dev.arc.launcher.data.learn.LearnCache
import dev.arc.launcher.data.learn.LearnCodec
import dev.arc.launcher.data.learn.LearnError
import dev.arc.launcher.data.learn.LearnHttp
import dev.arc.launcher.data.learn.LearnParse
import dev.arc.launcher.data.learn.LearnRepository
import dev.arc.launcher.data.learn.LearnSummarizer
import dev.arc.launcher.data.learn.LearnTransport
import dev.arc.launcher.data.learn.OfflineLibrary
import dev.arc.launcher.data.learn.SpacePhoto
import dev.arc.launcher.data.learn.WikiCard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.time.LocalDate

/** Learn & Help: parsing of real (trimmed) API answers saved in test resources, cache policy and attribution. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LearnSourcesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun res(name: String) = javaClass.classLoader!!.getResource("learn/$name")!!.readText()

    private val day = LocalDate.of(2026, 12, 24)

    /** Serves fixtures by URL; counts calls; [offline] makes every request fail. */
    private inner class Fixtures : LearnTransport {
        val calls = mutableListOf<String>()
        var offline = false
        override fun get(url: String, accept: String, maxBytes: Int): ByteArray {
            calls += url
            if (offline) throw LearnError("offline")
            val body = when {
                url.contains("/feed/v1/wikipedia/en/") -> res("feed_en.json")
                url.contains("/feed/v1/wikipedia/ar/") -> res("feed_ar.json")
                url.contains("/page/summary/") -> res("summary_en.json")
                url.contains("/search/title") -> res("search_en.json")
                url.contains("planetary/apod") -> throw LearnError("HTTP 503", 503)
                url.contains("images-api.nasa.gov") -> res("nasa_search.json")
                url.contains("query.wikidata.org") -> res("country_ae.json")
                else -> throw LearnError("HTTP 404", 404)
            }
            return body.toByteArray()
        }
    }

    private fun repo(t: LearnTransport, now: () -> Long = { 1_000_000L }, max: Long = LearnCache.DEFAULT_MAX_BYTES) =
        LearnRepository(LearnCache(tmp.newFolder(), max, now), t, now, { day })

    // ---------------------------------------------------------------- parsing

    @Test fun englishFeedHasEverySection() {
        val f = LearnParse.feed(res("feed_en.json"), "en", day.toString())
        assertEquals("Nativity (Christus)", f.featured?.title)
        assertTrue(f.featured!!.extract.startsWith("The Nativity is a devotional"))
        assertEquals("https://en.wikipedia.org/wiki/Nativity_(Christus)", f.featured!!.pageUrl)
        assertTrue(f.featured!!.thumbUrl!!.startsWith("https://"))
        assertEquals("CC BY-SA 4.0", f.picture?.license)
        assertEquals("Dllu", f.picture?.artist)
        assertTrue(f.news.isNotEmpty())
        assertFalse("news story is HTML-stripped", f.news.first().text.contains("<"))
        assertEquals(2021, f.onThisDay.first().year)
        assertEquals(3, f.didYouKnow.size)
        assertTrue(f.didYouKnow.first().text.contains("Lotus Temple"))
        assertEquals(3, f.mostRead.size)
    }

    @Test fun arabicFeedHasNoFeaturedArticleOrNews() {
        val f = LearnParse.feed(res("feed_ar.json"), "ar", day.toString())
        assertNull(f.featured)
        assertTrue(f.news.isEmpty())
        assertTrue(f.mostRead.isNotEmpty())
        assertTrue(f.onThisDay.isNotEmpty())
        assertTrue(f.didYouKnow.isNotEmpty())
        assertEquals("ar", f.mostRead.first().lang)
        assertTrue(f.mostRead.first().pageUrl!!.startsWith("https://ar.wikipedia.org/"))
    }

    @Test fun arabicFallsBackToEnglishOnlyForMissingSections() = runBlocking {
        val t = Fixtures()
        val r = repo(t).today("ar")
        val f = r.feed!!
        assertEquals("ar", f.lang)
        assertEquals("en", f.featured?.lang) // no Arabic featured article: English one
        assertTrue(f.news.all { it.lang == "en" })
        assertTrue(f.onThisDay.all { it.lang == "ar" }) // Arabic has its own
        assertFalse(r.stale)
    }

    @Test fun summarySearchNasaAndSparqlParse() {
        val s = LearnParse.summary(res("summary_en.json"), "en")!!
        assertEquals("Dubai", s.title)
        assertTrue(s.extract.contains("United Arab Emirates"))
        val hits = LearnParse.search(res("search_en.json"), "en")
        assertEquals("Dubai", hits.first().title)
        assertTrue("protocol-relative thumb upgraded", hits.first().thumbUrl!!.startsWith("https://"))
        val nasa = LearnParse.nasaSearch(res("nasa_search.json"))
        assertEquals("Weighing in on the Dumbbell Nebula", nasa.first().title)
        assertTrue(nasa.first().imageUrl!!.endsWith("~thumb.jpg"))
        assertNull(nasa.first().copyright)
        val rows = LearnParse.sparql(res("sparql_uae.json"))
        assertEquals("9890400", rows.single()["pop"])
        assertEquals("Abu Dhabi", rows.single()["capitalLabel"])
    }

    @Test fun countryFactsAreReadable() {
        val facts = LearnRepository.countryFactsFrom(LearnParse.sparql(res("country_ae.json")))
        val m = facts.associate { it.label to it.value }
        assertEquals("United Arab Emirates", m["Country"])
        assertEquals("9,890,400", m["Population"])
        assertEquals("83,600 km²", m["Area"])
        assertEquals("1971", m["Founded"])
        assertEquals("Abu Dhabi", m["Capital"])
    }

    @Test fun apodWithCopyrightIsCredited() {
        val p = LearnParse.apod(
            """{"date":"2026-12-24","title":"Orion","explanation":"A nebula.","media_type":"image","url":"https://apod.nasa.gov/apod/image/2612/orion.jpg","copyright":"\nJane Doe\n"}"""
        )!!
        assertEquals("© Jane Doe", p.attribution.license)
        assertEquals("https://apod.nasa.gov/apod/ap261224.html", p.pageUrl)
        assertEquals(SpacePhoto.Source.APOD, p.source)
    }

    @Test fun apodOutageFallsBackToTheImageLibrary() = runBlocking {
        val t = Fixtures()
        val p = repo(t).spacePhoto()!!
        assertEquals(SpacePhoto.Source.LIBRARY, p.source)
        assertEquals("Public domain (NASA)", p.attribution.license)
        assertTrue(t.calls.any { it.contains("DEMO_KEY") })
    }

    // ---------------------------------------------------------------- attribution

    @Test fun wikipediaCardsCarryAttributionAndLink() {
        val f = LearnParse.feed(res("feed_en.json"), "en", day.toString())
        val cards = listOfNotNull(f.featured) + f.mostRead + f.onThisDay.mapNotNull { it.page }
        cards.forEach { c ->
            assertEquals(Attribution.WIKIPEDIA, c.attribution.source)
            assertTrue(c.attribution.line.contains("CC BY-SA 4.0"))
            assertTrue(c.attribution.url!!.startsWith("https://en.wikipedia.org/wiki/"))
        }
        assertEquals("Wikimedia Commons", f.picture!!.attribution.source)
        assertTrue(f.picture!!.attribution.line.contains("Dllu"))
    }

    // ---------------------------------------------------------------- cache

    @Test fun feedIsCachedAndRefreshedAtMostEverySixHours() = runBlocking {
        val t = Fixtures()
        var now = 1_000_000L
        val r = repo(t, { now })
        r.today("en")
        assertEquals(1, t.calls.size)
        now += 60 * 60 * 1000 // 1 h later: served from cache
        r.today("en")
        assertEquals(1, t.calls.size)
        assertEquals("Nativity (Christus)", r.cachedToday("en")?.featured?.title) // instant, no network
        now += 6 * 60 * 60 * 1000 // 7 h after the first fetch: refreshed once
        r.today("en")
        assertEquals(2, t.calls.size)
    }

    @Test fun offlineServesTheSavedCopy() = runBlocking {
        val t = Fixtures()
        var now = 1_000_000L
        val r = repo(t, { now })
        r.today("en")
        t.offline = true
        now += 24L * 60 * 60 * 1000
        val res = r.today("en")
        assertEquals("Nativity (Christus)", res.feed?.featured?.title)
        assertTrue(res.stale)
    }

    @Test fun cachedFeedIsCompactAndRoundTrips() = runBlocking {
        val r = repo(Fixtures())
        r.today("en")
        assertTrue("cache holds the trimmed feed, not the raw answer: ${r.cacheBytes()}", r.cacheBytes() < 40_000)
        val f = LearnParse.feed(res("feed_en.json"), "en", day.toString())
        assertEquals(f, LearnCodec.feedFromJson(LearnCodec.feedToJson(f)))
    }

    @Test fun cacheEvictsOldestOverCapAndOldDays() {
        var now = 0L
        val dir = tmp.newFolder()
        val cache = LearnCache(dir, maxBytes = 3_000, clock = { now })
        val blob = "x".repeat(900)
        for (i in 0 until 5) { now += 10_000; cache.putText("k$i", blob) }
        assertTrue(cache.sizeBytes() <= 3_000)
        assertNull("oldest evicted", cache.getText("k0"))
        assertNotNull("newest kept", cache.getText("k4"))

        val days = LearnCache(tmp.newFolder(), clock = { now })
        days.putText("feed_en_2026-12-20", "{}")
        days.putText("feed_en_2026-12-24", "{}")
        days.putText("ai_en_abc", "summary")
        days.trim("2026-12-24")
        assertNull(days.getText("feed_en_2026-12-20"))
        assertNotNull(days.getText("feed_en_2026-12-24"))
        assertNotNull(days.getText("ai_en_abc"))
    }

    // ---------------------------------------------------------------- network policy

    @Test fun onlyHttpsToKnownHosts() {
        assertTrue(LearnHttp.isAllowed("https://ar.wikipedia.org/api/rest_v1/page/summary/x"))
        assertTrue(LearnHttp.isAllowed("https://api.wikimedia.org/feed/v1/wikipedia/en/featured/2026/12/24"))
        assertTrue(LearnHttp.isAllowed("https://images-assets.nasa.gov/image/a~thumb.jpg"))
        assertFalse(LearnHttp.isAllowed("http://en.wikipedia.org/wiki/X"))
        assertFalse(LearnHttp.isAllowed("https://evil.example.com/"))
        assertFalse(LearnHttp.isAllowed("https://en.wikipedia.org.evil.com/"))
        assertFalse(LearnHttp.isAllowed("https://user@en.wikipedia.org/"))
    }

    @Test fun oversizedBodyIsRefused() {
        try {
            LearnHttp.readCapped(ByteArrayInputStream(ByteArray(2_000)), 1_000)
            throw AssertionError("expected a size error")
        } catch (e: LearnError) {
            assertTrue(e.message!!.contains("too large"))
        }
    }

    // ---------------------------------------------------------------- AI summary

    @Test fun aiSummaryIsCachedPerArticleAndLanguage() = runBlocking {
        val asked = mutableListOf<Pair<String, String>>()
        val s = LearnSummarizer(LearnCache(tmp.newFolder()), { true }) { sys, text -> asked += sys to text; "Short summary." }
        val card = WikiCard("Dubai", "Dubai is a city. ".repeat(1_000), pageUrl = "https://en.wikipedia.org/wiki/Dubai")
        assertEquals("Short summary.", s.summarize(card, "ar"))
        assertEquals("Short summary.", s.summarize(card, "ar"))
        assertEquals("second view costs nothing", 1, asked.size)
        assertTrue(asked[0].first.contains("Arabic"))
        assertTrue(asked[0].first.contains("Only use the given text"))
        assertTrue(asked[0].second.length <= LearnSummarizer.MAX_INPUT_CHARS)
        assertEquals("Short summary.", s.cached(card, "ar"))
        assertNull(s.cached(card, "en"))
        assertFalse(LearnSummarizer(LearnCache(tmp.newFolder()), { false }) { _, _ -> "" }.isAvailable())
    }

    // ---------------------------------------------------------------- offline packs

    @Test fun packsAreSmallestFirstAndFullOnesAreSeparate() {
        val rec = OfflineLibrary.recommended("ar")
        assertEquals("wikipedia_ar_medicine_mini", rec.first().name)
        assertEquals(rec.sortedBy { it.bytes }, rec)
        assertTrue(rec.none { it.full })
        assertTrue(rec.any { it.name == "wikipedia_en_top_mini" })
        val full = OfflineLibrary.full("en")
        assertEquals(listOf("wikipedia_en_all_mini", "wikipedia_en_all_nopic", "wikipedia_en_all_maxi"), full.map { it.name })
        assertEquals("119 GB", full.last().sizeLabel)
        assertEquals("https://download.kiwix.org/zim/wikipedia_en_all_maxi.zim", full.last().url)
        assertFalse(OfflineLibrary.fits(full.last(), free = 64L shl 30))
        assertTrue(OfflineLibrary.fits(rec.first(), free = 4L shl 30))
    }
}
