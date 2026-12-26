package dev.arc.launcher.robo

import dev.arc.launcher.data.markets.FxRow
import dev.arc.launcher.data.markets.Karat
import dev.arc.launcher.data.markets.MarketMath
import dev.arc.launcher.data.markets.MarketSource
import dev.arc.launcher.data.markets.Markets
import dev.arc.launcher.data.markets.MarketsCache
import dev.arc.launcher.data.markets.MarketsCodec
import dev.arc.launcher.data.markets.MarketsError
import dev.arc.launcher.data.markets.MarketsFormat
import dev.arc.launcher.data.markets.MarketsHttp
import dev.arc.launcher.data.markets.MarketsParse
import dev.arc.launcher.data.markets.MarketsPrefs
import dev.arc.launcher.data.markets.MarketsRepository
import dev.arc.launcher.data.markets.MarketsSnapshot
import dev.arc.launcher.data.markets.MarketsTransport
import dev.arc.launcher.data.markets.MarketsUrls
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Markets card data: parsing of live-captured fixtures (2026-12-24), gram/karat maths, cache TTL and fallbacks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MarketsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun res(name: String) = javaClass.classLoader!!.getResource("markets/$name")!!.readText()

    private val pagesLatest = MarketsUrls.currencyApi()[0]
    private val jsdLatest = MarketsUrls.currencyApi()[1]
    private val pagesPrev = MarketsUrls.currencyApi("2026-12-22")[0]

    /** Everything working: URL → fixture. */
    private val allUp = mapOf(
        MarketsUrls.goldApi("XAU") to "goldapi_xau.json",
        MarketsUrls.goldApi("XAG") to "goldapi_xag.json",
        MarketsUrls.goldApi("BTC") to "goldapi_btc.json",
        MarketsUrls.ER_API to "erapi_usd.json",
        pagesLatest to "currencyapi_usd_latest.json",
        jsdLatest to "currencyapi_usd_latest.json",
        pagesPrev to "currencyapi_usd_2026-12-22.json",
        MarketsUrls.COINGECKO to "coingecko_simple.json",
        MarketsUrls.YAHOO_BRENT[0] to "yahoo_bz.json",
        MarketsUrls.YAHOO_BRENT[1] to "yahoo_bz.json",
    )

    /** Serves fixtures by URL and records every request; URLs not in [routes] fail like a dead host. */
    private class Fixtures(val routes: Map<String, String>, val load: (String) -> String) : MarketsTransport {
        val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
        override fun get(url: String, maxBytes: Int): ByteArray {
            calls += url
            assertTrue("not allow-listed: $url", MarketsHttp.isAllowed(url))
            val name = routes[url] ?: throw MarketsError("HTTP 503", 503)
            return load(name).toByteArray()
        }
    }

    private var now = Instant.parse("2026-12-24T12:45:00Z").toEpochMilli()
    private val hour = 60L * 60 * 1000

    private fun repo(t: MarketsTransport, cacheFile: File = File(tmp.root, "m/snapshot.json")) =
        MarketsRepository(t, MarketsCache(cacheFile)) { now }

    private val ae = MarketsPrefs(local = "AED")

    // ------------------------------------------------------------------------------------------ parsing

    @Test fun parsesGoldApi() {
        val gold = MarketsParse.goldApi(res("goldapi_xau.json"), "XAU")
        assertEquals(3638.879883, gold.usd, 0.0)
        assertEquals(Instant.parse("2026-12-24T12:42:40Z").toEpochMilli(), gold.at)
        assertEquals(42.431999, MarketsParse.goldApi(res("goldapi_xag.json"), "XAG").usd, 0.0)
        // Wrong symbol, junk and non-positive prices are rejected.
        assertThrows(MarketsError::class.java) { MarketsParse.goldApi(res("goldapi_xag.json"), "XAU") }
        assertThrows(MarketsError::class.java) { MarketsParse.goldApi("<html>", "XAU") }
        assertThrows(MarketsError::class.java) { MarketsParse.goldApi("""{"symbol":"XAU","price":0,"updatedAt":"2026-12-24T12:42:40Z"}""", "XAU") }
    }

    @Test fun parsesExchangeRateApi() {
        val t = MarketsParse.erApi(res("erapi_usd.json"))
        assertEquals(3.6725, t.rates["AED"]!!, 0.0)
        assertEquals(92.913407, t.rates["INR"]!!, 0.0)
        assertEquals(276.593514, t.rates["PKR"]!!, 0.0)
        assertEquals(1798070551000L, t.at)
        assertThrows(MarketsError::class.java) { MarketsParse.erApi("""{"result":"error","error-type":"unsupported-code"}""") }
    }

    @Test fun parsesCurrencyApi() {
        val t = MarketsParse.currencyApi(res("currencyapi_usd_latest.json"))
        assertEquals("2026-12-23", t.date)
        assertEquals(Instant.parse("2026-12-23T00:00:00Z").toEpochMilli(), t.at)
        assertEquals(3.6725, t.rates["AED"]!!, 0.0)
        assertEquals(1 / 0.0002785644, t.usdPrice("XAU")!!, 1e-9) // metals are ounces per USD
        assertEquals(1 / 0.024364137, t.usdPrice("XAG")!!, 1e-9)
        assertEquals("2026-12-22", MarketsParse.currencyApi(res("currencyapi_usd_2026-12-22.json")).date)
    }

    @Test fun parsesCoinGecko() {
        val m = MarketsParse.coinGecko(res("coingecko_simple.json"))
        assertEquals(48415.0, m["bitcoin"]!!.usd, 0.0)
        assertEquals(2.375959519045592, m["bitcoin"]!!.change24hPct!!, 1e-12)
        assertEquals(1565.85, m["ethereum"]!!.usd, 0.0)
        assertEquals(1798116116000L, m["bitcoin"]!!.at)
        assertThrows(MarketsError::class.java) { MarketsParse.coinGecko("""{"status":{"error_code":429}}""") }
    }

    @Test fun parsesYahooBrent() {
        val q = MarketsParse.yahooChart(res("yahoo_bz.json"))
        assertEquals(87.89, q.usd, 0.0)
        assertEquals(88.45, q.prevUsd!!, 0.0)
        assertEquals(1798115533000L, q.at)
        assertEquals(-0.6331, q.changePct!!, 1e-3)
    }

    // ------------------------------------------------------------------------------------------ maths

    @Test fun gramAndKaratMathInAed() {
        // AED/gram = USD/oz × 3.6725 / 31.1034768
        assertEquals(11.807361677328625, MarketMath.perGram(100.0, 3.6725), 1e-12)
        val g24 = MarketMath.perGram(3638.879883, 3.6725)
        assertEquals(429.65570878936273, g24, 1e-9)
        assertEquals(393.56462925105626, MarketMath.karat(g24, Karat.K22), 1e-9) // 91.6 %
        assertEquals(375.9487451906924, MarketMath.karat(g24, Karat.K21), 1e-9)  // 87.5 %
        assertEquals(322.24178159202205, MarketMath.karat(g24, Karat.K18), 1e-9) // 75 %
        assertEquals(5.010099588850466, MarketMath.perGram(42.431999, 3.6725), 1e-12)
        assertEquals("429.66", MarketsFormat.money(g24))
        assertEquals("393.56", MarketsFormat.money(MarketMath.karat(g24, Karat.K22)))
    }

    @Test fun pegBeatsFetchedRate() {
        // A slightly-off fetched AED rate must not move the gold maths: AED uses the 3.6725 peg.
        assertEquals(3.6725, MarketMath.usdToLocal("AED", mapOf("AED" to 3.6731))!!, 0.0)
        assertEquals(92.9, MarketMath.usdToLocal("INR", mapOf("INR" to 92.9))!!, 0.0)
        assertNull(MarketMath.usdToLocal("INR", emptyMap()))
        assertEquals(1.0, MarketMath.usdToLocal("USD", emptyMap())!!, 0.0)
    }

    @Test fun fxRowsReadTheNaturalWay() {
        val rates = MarketsParse.erApi(res("erapi_usd.json")).rates
        fun row(code: String) = FxRow(code, MarketMath.localPer(code, "AED", rates)!!, "AED").text
        assertEquals("1 USD = 3.6725 AED", row("USD"))
        assertEquals("1 EUR = 3.9215 AED", row("EUR"))
        assertEquals("1 GBP = 4.6834 AED", row("GBP"))
        assertEquals("1 AED = 25.30 INR", row("INR"))
        assertEquals("1 AED = 75.31 PKR", row("PKR"))
        assertEquals("1 AED = 17.49 PHP", row("PHP"))
        assertEquals("1 SAR = 0.9793 AED", row("SAR")) // both pegged: 3.6725 / 3.75
    }

    @Test fun changeFormatting() {
        assertEquals("▲ 1.37%", MarketsFormat.change(1.3662))
        assertEquals("▼ 0.63%", MarketsFormat.change(-0.6331))
        assertEquals("• 0.00%", MarketsFormat.change(0.001))
        assertEquals("24 Dec, 16:42", MarketsFormat.time(Instant.parse("2026-12-24T12:42:40Z").toEpochMilli(), ZoneId.of("Asia/Dubai")))
    }

    @Test fun currencyFromCountry() {
        assertEquals("AED", Markets.currencyFor(listOf("ae", "us", "US")))
        assertEquals("PKR", Markets.currencyFor(listOf(null, "", "PK")))
        assertEquals("INR", Markets.currencyFor(listOf("xx1", "in")))
        assertEquals("USD", Markets.currencyFor(listOf(null, "")))
        assertEquals(listOf("USD", "EUR", "GBP", "INR", "PKR", "PHP"), Markets.defaultFx("AED"))
        assertFalse("PKR" in Markets.defaultFx("PKR"))
    }

    // ------------------------------------------------------------------------------------------ repository

    @Test fun unofficialYahooSourceIsOptInAndOffByDefault() = runBlocking {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.getSharedPreferences("markets", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val settings = dev.arc.launcher.data.markets.MarketsSettings(ctx)
        assertFalse(settings.prefs().moreMarkets)
        assertFalse(settings.prefs().brent)
        // An old "Brent on" without the unofficial-source opt-in fetches nothing from Yahoo.
        settings.setOil(true)
        assertFalse(settings.prefs().brent)
        val t = Fixtures(allUp, ::res)
        val s = repo(t).load(settings.prefs())
        assertNull(s.brent)
        assertTrue(t.calls.toString(), t.calls.none { "yahoo" in it })
        // Opting in turns Brent on with it; opting out turns both off.
        settings.setMoreMarkets(true)
        assertTrue(settings.prefs().brent)
        val t2 = Fixtures(allUp, ::res)
        assertNotNull(repo(t2, File(tmp.root, "m2/snapshot.json")).load(settings.prefs()).brent)
        assertTrue(t2.calls.any { "yahoo" in it })
        settings.setMoreMarkets(false)
        assertFalse(settings.prefs().oil || settings.prefs().moreMarkets)
    }

    @Test fun fullFetchUsesPrimarySources() = runBlocking {
        val t = Fixtures(allUp, ::res)
        val s = repo(t).load(ae.copy(oil = true, crypto = true, moreMarkets = true))
        assertFalse(s.stale)
        assertEquals(MarketSource.GOLD_API, s.gold!!.source)
        assertEquals(429.65570878936273, s.goldPerGram(Karat.K24)!!, 1e-9)
        assertEquals(393.56462925105626, s.goldPerGram(Karat.K22)!!, 1e-9)
        assertEquals(5.010099588850466, s.silverPerGram()!!, 1e-12)
        // Change vs the previous daily reference (currency-api 2026-12-23: 1/0.0002785644 USD/oz).
        val ref = 1 / 0.0002785644
        assertEquals((3638.879883 - ref) / ref * 100, s.gold!!.changePct!!, 1e-9)
        assertEquals(MarketSource.ER_API, s.fxSource)
        assertEquals(listOf("1 USD = 3.6725 AED", "1 EUR = 3.9215 AED", "1 GBP = 4.6834 AED", "1 AED = 25.30 INR", "1 AED = 75.31 PKR", "1 AED = 17.49 PHP"), s.fxRows.map { it.text })
        assertEquals(MarketSource.COINGECKO, s.bitcoin!!.source)
        assertEquals(2.375959519045592, s.bitcoin!!.changePct!!, 1e-9)
        assertEquals(87.89, s.brent!!.usd, 0.0)
        assertTrue(MarketSource.ER_API in s.sources) // required attribution is on the card
        assertTrue(MarketSource.COINGECKO in s.sources)
        assertTrue(s.errors.isEmpty())
        assertFalse(t.calls.any { it == pagesPrev }) // the day-before snapshot is only needed on the fallback path
        assertTrue(s.speech().startsWith("Gold, 24 karat: 429.66 dirhams per gram, up 1.4 percent. 22 karat: 393.56 dirhams per gram."))
    }

    @Test fun fallbackOrderWhenPrimariesFail() = runBlocking {
        // gold-api, open.er-api, CoinGecko, Yahoo query1 and the Pages host are down.
        val routes = mapOf(
            jsdLatest to "currencyapi_usd_latest.json",
            MarketsUrls.currencyApi("2026-12-22")[1] to "currencyapi_usd_2026-12-22.json",
            MarketsUrls.goldApi("BTC") to "goldapi_btc.json",
            MarketsUrls.YAHOO_BRENT[1] to "yahoo_bz.json",
        )
        val t = Fixtures(routes, ::res)
        val s = repo(t).load(ae.copy(oil = true, crypto = true, moreMarkets = true))
        // Gold from the daily snapshot, change vs the day before.
        assertEquals(MarketSource.CURRENCY_API, s.gold!!.source)
        assertEquals(1 / 0.0002785644, s.gold!!.usd, 1e-9)
        val prev = MarketsParse.currencyApi(res("currencyapi_usd_2026-12-22.json")).usdPrice("XAU")!!
        assertEquals(prev, s.gold!!.prevUsd!!, 1e-9)
        assertEquals(MarketMath.perGram(1 / 0.0002785644, 3.6725), s.goldPerGram()!!, 1e-9)
        // FX from currency-api.
        assertEquals(MarketSource.CURRENCY_API, s.fxSource)
        assertEquals("1 USD = 3.6725 AED", s.fxRows.first().text)
        // Crypto from gold-api, Brent from query2.
        assertEquals(MarketSource.GOLD_API, s.bitcoin!!.source)
        assertEquals(48437.589844, s.bitcoin!!.usd, 0.0)
        assertEquals(87.89, s.brent!!.usd, 0.0)
        // Order inside each chain.
        fun idx(u: String) = t.calls.indexOf(u).also { assertTrue("never asked $u", it >= 0) }
        assertTrue(idx(pagesLatest) < idx(jsdLatest))
        assertTrue(idx(MarketsUrls.COINGECKO) < idx(MarketsUrls.goldApi("BTC")))
        assertTrue(idx(MarketsUrls.YAHOO_BRENT[0]) < idx(MarketsUrls.YAHOO_BRENT[1]))
        assertTrue(idx(MarketsUrls.goldApi("XAU")) >= 0)
        assertTrue(MarketSource.ER_API !in s.sources)
    }

    @Test fun cacheTtlAndOfflineFallback() = runBlocking {
        val file = File(tmp.root, "ttl/snapshot.json")
        val up = Fixtures(allUp, ::res)
        val first = repo(up, file).load(ae)
        val n = up.calls.size
        assertTrue(n >= 4)

        now += 3 * hour - 60_000 // 2 h 59 m later: served from the file, no network
        val cached = repo(up, file).load(ae)
        assertEquals(n, up.calls.size)
        assertEquals(first.gold, cached.gold)
        assertFalse(cached.stale)
        assertTrue(repo(up, file).isFresh(ae))

        // A forced refresh within 10 minutes of the fetch still doesn't hit the network.
        now = first.fetchedAt + 5 * 60_000
        repo(up, file).load(ae, force = true)
        assertEquals(n, up.calls.size)

        now = first.fetchedAt + 3 * hour + 60_000 // past the TTL, offline: stale copy, not an error
        assertFalse(repo(up, file).isFresh(ae))
        val down = Fixtures(emptyMap(), ::res)
        val stale = repo(down, file).load(ae)
        assertTrue(stale.stale)
        assertEquals(first.gold!!.usd, stale.gold!!.usd, 0.0)
        val tried = down.calls.size
        assertTrue(tried > 0)

        now += 5 * 60_000 // retry back-off after a failed attempt
        repo(down, file).load(ae)
        assertEquals(tried, down.calls.size)

        now += 20 * 60_000 // back online after the back-off: refetches
        val again = Fixtures(allUp, ::res)
        assertFalse(repo(again, file).load(ae).stale)
        assertTrue(again.calls.isNotEmpty())
    }

    @Test fun enablingAnOptInRefetchesEvenWhenFresh() = runBlocking {
        val file = File(tmp.root, "optin/snapshot.json")
        val t = Fixtures(allUp, ::res)
        val s = repo(t, file).load(ae)
        assertNull(s.bitcoin)
        val n = t.calls.size
        val withCrypto = repo(t, file).load(ae.copy(crypto = true))
        assertTrue(t.calls.size > n)
        assertNotNull(withCrypto.bitcoin)
        // Turning it off again hides it without a fetch.
        val m = t.calls.size
        assertNull(repo(t, file).load(ae).bitcoin)
        assertEquals(m, t.calls.size)
    }

    @Test fun nothingCachedAndOffline() = runBlocking {
        val s = repo(Fixtures(emptyMap(), ::res)).load(ae)
        assertTrue(s.stale)
        assertFalse(s.hasAnything)
        assertTrue(s.errors.isNotEmpty())
    }

    @Test fun codecRoundTrip() = runBlocking {
        val s = repo(Fixtures(allUp, ::res)).load(ae.copy(oil = true, crypto = true, moreMarkets = true))
        val back = MarketsCodec.decode(MarketsCodec.encode(s))
        assertEquals(s.copy(stale = false), back.copy(fxCodes = s.fxCodes))
    }

    // ------------------------------------------------------------------------------------------ http policy

    @Test fun hostAllowlist() {
        assertTrue(MarketsHttp.isAllowed("https://api.gold-api.com/price/XAU"))
        assertTrue(MarketsHttp.isAllowed("https://open.er-api.com/v6/latest/USD"))
        assertTrue(MarketsHttp.isAllowed("https://2026-12-22.currency-api.pages.dev/v1/currencies/usd.min.json"))
        assertTrue(MarketsHttp.isAllowed("https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@latest/v1/currencies/usd.min.json"))
        assertTrue(MarketsUrls.YAHOO_BRENT.all(MarketsHttp::isAllowed))
        assertTrue(MarketsHttp.isAllowed(MarketsUrls.COINGECKO))
        assertFalse(MarketsHttp.isAllowed("http://open.er-api.com/v6/latest/USD")) // https only
        assertFalse(MarketsHttp.isAllowed("https://evil.example/price"))
        assertFalse(MarketsHttp.isAllowed("https://cdn.jsdelivr.net/npm/other-package@1/x.json")) // only that package
        assertFalse(MarketsHttp.isAllowed("https://user@api.gold-api.com/price/XAU"))
        assertFalse(MarketsHttp.isAllowed("https://api.gold-api.com:8443/price/XAU"))
        assertFalse(MarketsHttp.isAllowed("https://evil.currency-api.pages.dev/x"))
        assertEquals("AndyLauncher/0.1 (dev.arc.launcher)", MarketsHttp.USER_AGENT)
    }

    @Test fun bodySizeCap() {
        assertThrows(MarketsError::class.java) { MarketsHttp.readCapped(ByteArrayInputStream(ByteArray(70_000)), MarketsHttp.MAX_BYTES) }
        assertEquals(1000, MarketsHttp.readCapped(ByteArrayInputStream(ByteArray(1000)), MarketsHttp.MAX_BYTES).size)
    }

    @Test fun disclaimerWording() {
        assertEquals("Indicative — may be delayed; not shop prices or financial advice.", MarketsSnapshot.DISCLAIMER)
    }
}
