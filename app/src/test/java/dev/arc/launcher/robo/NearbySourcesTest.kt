package dev.arc.launcher.robo

import dev.arc.launcher.data.learn.LearnCache
import dev.arc.launcher.data.learn.LearnError
import dev.arc.launcher.data.learn.LearnHttp
import dev.arc.launcher.data.learn.LearnSummarizer
import dev.arc.launcher.data.learn.LearnTransport
import dev.arc.launcher.data.nearby.Geo
import dev.arc.launcher.data.nearby.HeatLevel
import dev.arc.launcher.data.nearby.LocationGate
import dev.arc.launcher.data.nearby.NearbyParse
import dev.arc.launcher.data.nearby.NearbyRepository
import dev.arc.launcher.data.nearby.NearbyUrls
import dev.arc.launcher.data.nearby.OpeningHours
import dev.arc.launcher.data.nearby.PlaceCategory
import dev.arc.launcher.data.nearby.PlaceGroup
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import java.time.LocalDate
import java.time.LocalDateTime

/** News, Nearby help and conditions: parsing of real (trimmed) answers, cache TTLs, fallbacks, consent and allowlist. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NearbySourcesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun res(name: String) = javaClass.classLoader!!.getResource("nearby/$name")!!.readText()

    private val dubai = 25.2048 to 55.2708

    private inner class Fixtures : LearnTransport {
        val calls = mutableListOf<String>()
        var offline = false
        var overpassDown = false
        override fun get(url: String, accept: String, maxBytes: Int): ByteArray {
            calls += url
            assertTrue("blocked: $url", LearnHttp.isAllowed(url))
            if (offline) throw LearnError("offline")
            val body = when {
                url.startsWith("https://news.google.com/rss?hl=ar&gl=AE") -> res("gnews_ae_ar.xml")
                url.startsWith("https://news.google.com/rss?hl=en-AE") -> res("gnews_us_redirect.xml") // Google redirects en-AE to the US edition
                url.contains("news.google.com/rss/search") -> res("gnews_search_ae_en.xml")
                url.contains("news.google.com/rss/headlines/section/geo") -> res("gnews_geo_dubai.xml")
                url.startsWith(NearbyUrls.OVERPASS) -> if (overpassDown) throw LearnError("HTTP 504", 504) else overpassBody(url)
                url.startsWith(NearbyUrls.OVERPASS_MIRROR) -> overpassBody(url)
                url.contains("air-quality-api") -> res("airquality_dubai.json")
                url.contains("api.open-meteo.com") -> res("openmeteo_dubai.json")
                url.contains("earthquake.usgs.gov") -> res("usgs_4.5_day.json")
                url.contains("api.aladhan.com") -> res("aladhan_dubai.json")
                url.contains("list=geosearch") -> res("geosearch_dubai_en.json")
                url.contains("/page/summary/") -> javaClass.classLoader!!.getResource("learn/summary_en.json")!!.readText()
                else -> throw LearnError("HTTP 404", 404)
            }
            return body.toByteArray()
        }

        private fun overpassBody(url: String) = if (url.contains("restaurant")) res("overpass_dubai_everyday.json") else res("overpass_dubai.json")
    }

    private var now = 1_798_120_000_000L // 2026-12-24T13:46Z
    private fun repo(t: LearnTransport) = NearbyRepository(LearnCache(tmp.newFolder(), 2L * 1024 * 1024) { now }, t, { now }, { LocalDate.of(2026, 12, 24) })

    // ---------------------------------------------------------------- news

    @Test fun googleNewsArabicEditionParses() {
        val f = NearbyParse.rss(res("gnews_ae_ar.xml"))
        assertEquals("AE", f.gl)
        assertEquals("AE:ar", f.ceid)
        assertEquals(6, f.items.size)
        val first = f.items.first()
        assertEquals("الجزيرة نت", first.source)
        assertFalse("publisher suffix is stripped from the headline", first.title.endsWith("الجزيرة نت"))
        assertTrue(first.link.startsWith("https://news.google.com/rss/articles/"))
        assertEquals(1798114278000L, first.publishedAt) // Thu, 24 Dec 2026 12:11:18 GMT
        assertFalse(first.snippet.contains("<"))
    }

    @Test fun redirectedEditionIsDetected() {
        val f = NearbyParse.rss(res("gnews_us_redirect.xml"))
        assertEquals("US", f.gl)
        assertEquals("en-US", f.hl)
    }

    @Test fun cleanTitleOnlyStripsTheOwnPublisher() {
        assertEquals("UAE investors pull stake", NearbyParse.cleanTitle("UAE investors pull stake - PBS", "PBS"))
        assertEquals("A - B", NearbyParse.cleanTitle("A - B", "PBS"))
    }

    @Test fun arabicUaeNewsUsesTheEditionAndCachesAnHour() = runBlocking {
        val t = Fixtures(); val r = repo(t)
        val a = r.localNews("AE", "ar")
        assertEquals(6, a.items.size)
        assertTrue(a.edition.label.startsWith("Top stories"))
        assertEquals(1, t.calls.size)
        now += 30 * 60 * 1000
        r.localNews("AE", "ar")
        assertEquals("fresh within 1 h: no request", 1, t.calls.size)
        now += 31 * 60 * 1000
        r.localNews("AE", "ar")
        assertEquals("refetched after 1 h", 2, t.calls.size)
    }

    @Test fun englishUaeFallsBackToSearchAndRemembersIt() = runBlocking {
        val t = Fixtures(); val r = repo(t)
        val a = r.localNews("AE", "en")
        assertTrue(a.edition.label, a.edition.label.contains("United Arab Emirates"))
        assertTrue(a.items.first().title.contains("United Arab Emirates") || a.items.any { it.title.contains("UAE") })
        assertEquals(2, t.calls.size)
        assertTrue(t.calls[1].contains("/rss/search?q=%22United%20Arab%20Emirates%22%20when%3A1d&hl=en-US&gl=US&ceid=US%3Aen"))
        now += 2 * 60 * 60 * 1000
        r.localNews("AE", "en")
        assertEquals("no-edition remembered: straight to search", 3, t.calls.size)
        assertTrue(t.calls[2].contains("/rss/search"))
    }

    @Test fun offlineNewsServesTheSavedCopyWithItsAge() = runBlocking {
        val t = Fixtures(); val r = repo(t)
        val saved = r.localNews("AE", "ar").savedAt
        now += 3 * 60 * 60 * 1000
        t.offline = true
        val b = r.localNews("AE", "ar")
        assertTrue(b.stale)
        assertEquals(saved, b.savedAt)
        assertEquals(6, b.items.size)
        assertEquals("3 h ago", Geo.age(b.savedAt, now))
        val nothing = repo(t).localNews("AE", "ar")
        assertTrue(nothing.items.isEmpty() && nothing.error != null)
    }

    @Test fun headlineSummaryUsesOnlyTheHeadline() = runBlocking {
        var seen = ""
        val s = LearnSummarizer(LearnCache(tmp.newFolder()), { true }) { sys, text -> seen = sys + "\n" + text; "It reports a deal." }
        val out = s.summarizeHeadline("US and China extend truce", "BBC", "US and China extend truce BBC", "en")
        assertEquals("It reports a deal.", out)
        assertTrue(seen.contains("Headline: US and China extend truce"))
        assertTrue(seen.contains("Do not add any facts"))
        assertFalse("snippet that only repeats the headline is dropped", seen.contains("Feed snippet"))
        assertEquals(out, s.cachedHeadline("US and China extend truce", "US and China extend truce BBC", "en"))
    }

    // ---------------------------------------------------------------- places

    @Test fun overpassHelpGroupParsesAndSortsByDistance() {
        val places = NearbyParse.overpass(res("overpass_dubai.json"), dubai.first, dubai.second, "en", wanted = PlaceCategory.of(PlaceGroup.HELP))
        assertEquals(places.map { it.distanceM }.sorted(), places.map { it.distanceM })
        assertTrue("bus shelters are not emergency shelters", places.none { it.category == PlaceCategory.SHELTER && it.kind == "Shelter" && it.lat == 25.2353271 })
        val mosque = places.first { it.category == PlaceCategory.MOSQUE }
        assertEquals("Mosque", mosque.kind)
        val polyclinic = places.first { it.name == "Iranian Polyclinic" }
        assertEquals(PlaceCategory.HOSPITAL, polyclinic.category)
        assertEquals("+97144046755", polyclinic.phone)
        assertEquals("Sa-Th 08:00-22:00", polyclinic.openingHours)
        assertTrue("English name used when the UI is English", places.any { it.name == "Al Maktoum Hospital" })
        val aed = places.first { it.category == PlaceCategory.AED }
        assertFalse(aed.named); assertEquals("Defibrillator (AED)", aed.name)
        PlaceCategory.of(PlaceGroup.HELP).forEach { c -> assertTrue("has $c", places.any { it.category == c }) }
    }

    @Test fun overpassEverydayGroupCoversTheNewCategories() {
        val places = NearbyParse.overpass(res("overpass_dubai_everyday.json"), 25.2, 55.27, "en", wanted = PlaceCategory.of(PlaceGroup.EVERYDAY))
        listOf(PlaceCategory.FOOD, PlaceCategory.GROCERY, PlaceCategory.MALL, PlaceCategory.PARK, PlaceCategory.TRANSIT, PlaceCategory.HOTEL,
            PlaceCategory.MUSEUM, PlaceCategory.EV, PlaceCategory.LIBRARY, PlaceCategory.SCHOOL, PlaceCategory.CAR_REPAIR, PlaceCategory.PARKING, PlaceCategory.TAXI)
            .forEach { c -> assertTrue("has $c", places.any { it.category == c }) }
        assertTrue(places.all { it.category.group == PlaceGroup.EVERYDAY })
    }

    @Test fun aMosqueThatIsAlsoAnAttractionStaysAMosqueForHelp() {
        val t = JSONObject().put("amenity", "place_of_worship").put("religion", "muslim").put("tourism", "attraction")
        assertEquals(PlaceCategory.MOSQUE, NearbyParse.classify(t)?.first)
        assertEquals(PlaceCategory.MUSEUM, NearbyParse.classify(t, setOf(PlaceCategory.MUSEUM))?.first)
        assertNull(NearbyParse.classify(JSONObject().put("amenity", "shelter").put("shelter_type", "public_transport")))
    }

    @Test fun overpassQueryUsesTheCellCentreAndPerCategoryRadius() {
        val (lat, lng) = Geo.cell(25.20483, 55.27081)
        assertEquals(25.2, lat, 1e-9); assertEquals(55.27, lng, 1e-9)
        val q = NearbyUrls.overpassQuery(lat, lng, setOf(PlaceCategory.FIRE, PlaceCategory.ATM))
        assertTrue(q, q.contains("nwr(around:20000,25.20000,55.27000)[amenity=fire_station];"))
        assertTrue(q.contains("nwr(around:2000,25.20000,55.27000)[amenity=atm];"))
        assertTrue(q.startsWith("[out:json][timeout:25];(") && q.endsWith(");out center tags;"))
    }

    @Test fun nearbyIsCachedADayPerCellAndFallsBackToTheMirror() = runBlocking {
        val t = Fixtures(); val r = repo(t)
        t.overpassDown = true
        val a = r.nearby(dubai.first, dubai.second)
        assertTrue(a.places.isNotEmpty())
        assertTrue("mirror used", t.calls.last().startsWith(NearbyUrls.OVERPASS_MIRROR))
        val n = t.calls.size
        // ~150 m away, same ~1 km cell: cache hit, distances recomputed.
        now += 60 * 60 * 1000
        val b = r.nearby(dubai.first - 0.0010, dubai.second + 0.0010)
        assertEquals(n, t.calls.size)
        assertEquals(b.places.map { it.distanceM }.sorted(), b.places.map { it.distanceM })
        assertTrue(a.places.first().distanceM != b.places.first().distanceM || a.places.first().id != b.places.first().id)
        now += 24 * 60 * 60 * 1000
        t.overpassDown = false
        r.nearby(dubai.first, dubai.second)
        assertEquals("refetched after a day: " + t.calls.map { it.take(60) }, n + 1, t.calls.size)
        // Offline: the saved copy with its age; lastNearby works without a new position.
        now += 25 * 60 * 60 * 1000
        t.offline = true
        val c = r.nearby(dubai.first, dubai.second)
        assertTrue(c.stale && c.places.isNotEmpty())
        assertNotNull(r.lastNearby())
    }

    @Test fun nearbyAllRunsOneQueryPerGroup() = runBlocking {
        val t = Fixtures(); val r = repo(t)
        val all = r.nearbyAll(dubai.first, dubai.second)
        assertEquals(2, t.calls.count { it.contains("interpreter") })
        assertTrue(all.places.any { it.category == PlaceCategory.HOSPITAL } && all.places.any { it.category == PlaceCategory.HOTEL })
        val last = r.lastNearby()!!.second
        assertTrue(last.places.any { it.category == PlaceCategory.HOTEL } && last.places.any { it.category == PlaceCategory.POLICE })
    }

    @Test fun openingHoursSubset() {
        val thu = LocalDateTime.of(2026, 12, 24, 13, 0) // Thursday
        val fri = LocalDateTime.of(2026, 12, 25, 10, 0)
        assertEquals(true, OpeningHours.isOpen("24/7", thu))
        assertEquals(true, OpeningHours.isOpen("Sa-Th 08:00-22:00", thu))
        assertEquals(false, OpeningHours.isOpen("Sa-Th 08:00-22:00", fri))
        assertEquals(false, OpeningHours.isOpen("Su-Th,Sa 10:00-00:00; Fr 14:00-01:00", fri))
        assertEquals(true, OpeningHours.isOpen("Su-Th,Sa 10:00-00:00; Fr 14:00-01:00", LocalDateTime.of(2026, 12, 26, 0, 30)))
        assertEquals("overnight spill", true, OpeningHours.isOpen("Fr 18:00-02:00", LocalDateTime.of(2026, 12, 26, 1, 0)))
        assertEquals(false, OpeningHours.isOpen("Mo-Fr 09:00-17:00; Th off", thu))
        assertEquals(true, OpeningHours.isOpen("Mo-Fr 09:00-12:00,13:00-18:00", thu))
        assertNull(OpeningHours.isOpen("Mon - Sun: 9am - 9pm", thu))
        assertNull(OpeningHours.isOpen("2025-01-01-2026-12-31 off", thu))
    }

    // ---------------------------------------------------------------- conditions

    @Test fun conditionsParseAndFilterQuakesWithin500Km() {
        val w = NearbyParse.weather(res("openmeteo_dubai.json"))!!
        assertEquals(22.2, w.tempC, 0.01)
        assertEquals("Clear", w.description)
        assertEquals("07:01", w.sunrise); assertEquals("17:35", w.sunset)
        assertEquals(1.0, w.uvNow!!, 0.01)
        assertEquals(HeatLevel.NONE, w.heat)
        assertEquals(HeatLevel.WARNING, HeatLevel.of(42.0)); assertEquals(HeatLevel.DANGER, HeatLevel.of(47.0))
        val a = NearbyParse.air(res("airquality_dubai.json"))!!
        assertEquals(87, a.usAqi); assertEquals("Moderate", a.category); assertFalse(a.warn)
        val q = NearbyParse.quakes(res("usgs_4.5_day.json"), dubai.first, dubai.second)
        assertEquals("only the Iran quake is within 500 km", 1, q.size)
        assertTrue(q.first().place.contains("Iran"))
        assertTrue(q.first().distanceKm in 300..500)
        val p = NearbyParse.prayer(res("aladhan_dubai.json"))!!
        assertEquals(listOf("Fajr", "Sunrise", "Dhuhr", "Asr", "Maghrib", "Isha"), p.times.map { it.first })
        assertEquals("05:39", p.times.first().second)
        assertTrue(p.hijri.contains("Rajab"))
    }

    @Test fun conditionsCacheAnHourAndRoundThePosition() = runBlocking {
        val t = Fixtures(); val r = repo(t)
        val c = r.conditions(dubai.first, dubai.second, "AE")
        assertNotNull(c.weather); assertNotNull(c.air); assertNotNull(c.prayer); assertEquals(1, c.quakes.size)
        assertTrue("prayer method for the UAE", t.calls.any { it.contains("aladhan") && it.contains("method=16") })
        assertTrue("position sent rounded to ~5 km", t.calls.filter { it.contains("open-meteo") }.all { it.contains("latitude=25.20&longitude=55.25") })
        assertTrue("USGS gets no position", t.calls.first { it.contains("usgs") } == NearbyUrls.USGS_45_DAY)
        val n = t.calls.size
        now += 59 * 60 * 1000
        r.conditions(dubai.first, dubai.second, "AE")
        assertEquals(n, t.calls.size)
        now += 2 * 60 * 1000
        t.offline = true
        val stale = r.conditions(dubai.first, dubai.second, "AE")
        assertTrue(stale.stale); assertNotNull(stale.weather)
    }

    @Test fun aroundYouFromGeoSearch() = runBlocking {
        val g = NearbyParse.geoSearch(res("geosearch_dubai_en.json"))
        assertEquals("Dubai", g.first().first)
        assertEquals(g.map { it.second }.sorted(), g.map { it.second })
        val t = Fixtures(); val r = repo(t)
        val list = r.aroundYou(dubai.first, dubai.second, "en", limit = 5, withSummaries = 2)
        assertEquals(5, list.size)
        assertTrue(list.first().card.extract.isNotBlank())
        assertTrue(t.calls.first().contains("list=geosearch") && t.calls.first().contains("gsradius=10000"))
        val n = t.calls.size
        r.aroundYou(dubai.first, dubai.second, "en")
        assertEquals("cached a day", n, t.calls.size)
    }

    // ---------------------------------------------------------------- policy

    @Test fun newHostsAreAllowedAndNothingElse() {
        listOf(
            "https://news.google.com/rss?hl=ar&gl=AE&ceid=AE:ar", NearbyUrls.OVERPASS + "?data=x", NearbyUrls.OVERPASS_MIRROR + "?data=x",
            NearbyUrls.forecast(25.2, 55.27), NearbyUrls.airQuality(25.2, 55.27), NearbyUrls.USGS_45_DAY,
            NearbyUrls.prayer(25.2, 55.27, "24-12-2026", "AE"), NearbyUrls.geoSearch("ar", 25.2, 55.27),
            "https://opds.library.kiwix.org/catalog/v2/entries", "https://ll.thespacedevs.com/2.3.0/launches/upcoming/",
        ).forEach { assertTrue(it, LearnHttp.isAllowed(it)) }
        assertFalse(LearnHttp.isAllowed("http://news.google.com/rss"))
        assertFalse(LearnHttp.isAllowed("https://overpass.kumi.systems/api/interpreter"))
        assertFalse(LearnHttp.isAllowed("https://news.google.com.evil.com/rss"))
        assertTrue(LearnHttp.isZimDownload("https://lb.download.kiwix.org/zim/wikipedia/wikipedia_ar_all_mini_2026-11.zim"))
        assertFalse(LearnHttp.isZimDownload("https://evil.example/zim/x.zim"))
        assertFalse(LearnHttp.isZimDownload("http://download.kiwix.org/zim/x.zim"))
        assertFalse(LearnHttp.isZimDownload("https://download.kiwix.org/zim/x.apk"))
    }

    @Test fun locationIsOnlyUsedAfterATap() {
        assertEquals(LocationGate.Step.ASK_PERMISSION, LocationGate.onTap(granted = false))
        assertEquals(LocationGate.Step.LOCATE, LocationGate.onTap(granted = true))
        assertEquals(LocationGate.Step.DENIED, LocationGate.onPermissionResult(mapOf("fine" to false, "coarse" to false)))
        assertEquals("approximate is enough", LocationGate.Step.LOCATE, LocationGate.onPermissionResult(mapOf("fine" to false, "coarse" to true)))
    }

    @Test fun distanceAndCellHelpers() {
        assertEquals(0.0, Geo.distanceM(25.0, 55.0, 25.0, 55.0), 0.001)
        assertEquals(111_195.0, Geo.distanceM(0.0, 0.0, 1.0, 0.0), 50.0)
        assertEquals(Geo.cellKey(25.2048, 55.2708), Geo.cellKey(25.2031, 55.2712))
        assertFalse(Geo.cellKey(25.2048, 55.2708) == Geo.cellKey(25.2200, 55.2708))
        assertEquals("850 m", Geo.formatDistance(853)); assertEquals("2.4 km", Geo.formatDistance(2_412)); assertEquals("15 km", Geo.formatDistance(15_300))
    }
}
