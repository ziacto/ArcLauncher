package dev.arc.launcher.data.markets

import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/*
 * Key-less market data sources, each verified live with curl on 2026-12-24 (fixtures in
 * app/src/test/resources/markets were captured from these exact URLs that day).
 *
 *  GOLD / SILVER spot (USD per troy ounce)
 *   1. api.gold-api.com/price/{XAU|XAG}  - free real-time price, no key, CORS on. Site terms: "The API is free to use,
 *      24/7 ... generous limit of 6 requests per second". No attribution required; credited anyway. Gives price +
 *      updatedAt only (no previous close).
 *   2. Fallback: fawazahmed0 currency-api (see below): usd.xau / usd.xag are ounces per USD in the daily snapshot.
 *   Change reference: the currency-api daily snapshot (≈ the previous day's close). NOTE stooq.com was the first choice
 *   but its CSV endpoint (q/l/?s=xauusd...) now answers 404 / a JavaScript proof-of-work page to non-browsers, so it is
 *   not usable from an app.
 *
 *  FX (units per USD)
 *   1. open.er-api.com/v6/latest/USD - ExchangeRate-API "Open Access": no key, updates once a day, rate limited (asks for
 *      at most one request per hour; abusers get HTTP 429 for 20 min), caching allowed, NO re-distribution, and
 *      ATTRIBUTION REQUIRED: a "Rates By Exchange Rate API" link to https://www.exchangerate-api.com on the page that
 *      uses the rates - the card always shows it when FX values from this source are visible.
 *   2. Fallback: fawazahmed0 currency-api - free, CC0, "no rate limits", daily snapshot of 200+ currencies, metals and
 *      crypto, served from Cloudflare Pages ({latest|yyyy-MM-dd}.currency-api.pages.dev) with jsDelivr
 *      (cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@{latest|date}) as the documented mirror. jsDelivr's "latest"
 *      can lag a day behind Pages. (frankfurter.app/ECB was rejected: no AED/PKR/SAR and it 301s to another host.)
 *   Pegged currencies (AED 3.6725, SAR 3.75, ...) use the official peg for the gold maths (see MarketMath.PEGS).
 *
 *  CRYPTO (optional, off by default)
 *   1. api.coingecko.com/api/v3/simple/price - public "demo-less" tier, no key, roughly 5-15 calls/min per IP and
 *      attribution required ("Data provided by CoinGecko"). Gives the 24 h change.
 *   2. Fallback: api.gold-api.com/price/{BTC|ETH} (no change) with the currency-api snapshot as reference.
 *
 *  BRENT (optional, off by default)
 *   1. query1.finance.yahoo.com/v8/finance/chart/BZ=F - unofficial, undocumented endpoint; Yahoo's terms allow personal,
 *      non-commercial use only and it may change without notice. regularMarketPrice + chartPreviousClose (range=1d).
 *   2. Fallback: the same path on query2.finance.yahoo.com. (FRED's keyless CSV timed out from here; EIA needs a key.)
 *
 * Every request: https only, host allowlist ([MarketsHttp.isAllowed]), User-Agent "AndyLauncher/0.1 (dev.arc.launcher)",
 * 6 s connect / 8 s read timeouts, 64 KB body cap, redirects followed by hand only to the same allowed host.
 */

class MarketsError(message: String, val code: Int = 0) : IOException(message)

/** Raw GET seam (fixtures in tests). Returns the body of a 2xx answer or throws [MarketsError]. */
fun interface MarketsTransport {
    fun get(url: String, maxBytes: Int): ByteArray
}

object MarketsHttp {
    const val USER_AGENT = "AndyLauncher/0.1 (dev.arc.launcher)"
    const val MAX_BYTES = 64 * 1024
    private const val CONNECT_MS = 6_000
    private const val READ_MS = 8_000
    private const val MAX_SAME_HOST_REDIRECTS = 2

    val ALLOWED_HOSTS = setOf(
        "api.gold-api.com",
        "open.er-api.com",
        "latest.currency-api.pages.dev",
        "cdn.jsdelivr.net",
        "api.coingecko.com",
        "query1.finance.yahoo.com", "query2.finance.yahoo.com",
    )

    /** Dated currency-api snapshots: "2026-12-22.currency-api.pages.dev". */
    private val DATED_PAGES = Regex("^\\d{4}-\\d{2}-\\d{2}\\.currency-api\\.pages\\.dev$")

    fun isAllowed(url: String): Boolean {
        val u = runCatching { URI(url) }.getOrNull() ?: return false
        if (!u.scheme.equals("https", ignoreCase = true) || u.userInfo != null) return false
        if (u.port != -1 && u.port != 443) return false
        val host = u.host?.lowercase() ?: return false
        if (host == "cdn.jsdelivr.net") return (u.rawPath ?: "").startsWith("/npm/@fawazahmed0/currency-api@")
        return host in ALLOWED_HOSTS || DATED_PAGES.matches(host)
    }

    /** Production transport. Blocking: call from Dispatchers.IO. */
    val default = MarketsTransport { url, maxBytes -> fetch(url, maxBytes) }

    private fun fetch(start: String, maxBytes: Int): ByteArray {
        var url = start
        repeat(MAX_SAME_HOST_REDIRECTS + 1) {
            if (!isAllowed(url)) throw MarketsError("Blocked address")
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_MS
                readTimeout = READ_MS
                useCaches = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            // A fully read response leaves the keep-alive socket in the pool for the next request; only a failure
            // (or an unread redirect) tears the connection down.
            var done = false
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: throw MarketsError("Redirect without a target", code)
                    val next = URL(URL(url), loc).toString()
                    if (URL(next).host != URL(url).host || !isAllowed(next)) throw MarketsError("Refused a redirect to another host", code)
                    url = next
                    return@repeat
                }
                if (code !in 200..299) throw MarketsError("HTTP $code", code)
                if (conn.contentLengthLong > maxBytes) throw MarketsError("Response too large")
                return conn.inputStream.use { readCapped(it, maxBytes) }.also { done = true }
            } catch (e: MarketsError) {
                throw e
            } catch (e: IOException) {
                throw MarketsError(e.message ?: "Network error")
            } finally {
                if (!done) conn.disconnect()
            }
        }
        throw MarketsError("Too many redirects")
    }

    internal fun readCapped(input: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > maxBytes) throw MarketsError("Response too large")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

object MarketsUrls {
    fun goldApi(symbol: String) = "https://api.gold-api.com/price/$symbol"
    const val ER_API = "https://open.er-api.com/v6/latest/USD"

    /** currency-api USD table: Pages first, jsDelivr mirror second. [date] null = latest. */
    fun currencyApi(date: String? = null): List<String> = listOf(
        "https://${date ?: "latest"}.currency-api.pages.dev/v1/currencies/usd.min.json",
        "https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@${date ?: "latest"}/v1/currencies/usd.min.json",
    )

    const val COINGECKO =
        "https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,ethereum&vs_currencies=usd&include_24hr_change=true&include_last_updated_at=true"

    val YAHOO_BRENT = listOf(
        "https://query1.finance.yahoo.com/v8/finance/chart/BZ=F?range=1d&interval=1d",
        "https://query2.finance.yahoo.com/v8/finance/chart/BZ=F?range=1d&interval=1d",
    )
}

/** A spot price with its time. */
data class Spot(val usd: Double, val at: Long)

/** A daily USD table: units of X per 1 USD, keys upper-case ("AED", "XAU", "BTC"). */
data class UsdTable(val rates: Map<String, Double>, val at: Long, val date: String = "") {
    /** USD price of one unit of [code] (for XAU: USD per troy ounce). */
    fun usdPrice(code: String): Double? = rates[code]?.takeIf { it > 0 }?.let { 1.0 / it }
}

/** Crypto from CoinGecko: price, 24 h change in percent. */
data class CoinPrice(val usd: Double, val change24hPct: Double?, val at: Long)

/** Pure parsers, one per source. They throw [MarketsError] on anything unexpected (bad JSON, missing/absurd values). */
object MarketsParse {

    private fun obj(text: String): JSONObject = runCatching { JSONObject(text) }.getOrElse { throw MarketsError("Bad JSON") }

    private fun sane(v: Double, what: String): Double {
        if (v.isNaN() || v.isInfinite() || v <= 0.0) throw MarketsError("Bad $what price")
        return v
    }

    /** gold-api.com: {"currency":"USD","price":3638.88,"symbol":"XAU","updatedAt":"2026-12-24T12:42:40Z"} */
    fun goldApi(text: String, expectSymbol: String): Spot {
        val o = obj(text)
        if (!o.optString("symbol").equals(expectSymbol, true)) throw MarketsError("Unexpected symbol")
        if (!o.optString("currency", "USD").equals("USD", true)) throw MarketsError("Unexpected currency")
        val price = sane(o.optDouble("price", Double.NaN), expectSymbol)
        val at = runCatching { Instant.parse(o.getString("updatedAt")).toEpochMilli() }.getOrElse { throw MarketsError("No quote time") }
        return Spot(price, at)
    }

    /** open.er-api.com: {"result":"success","time_last_update_unix":…,"base_code":"USD","rates":{"AED":3.6725,…}} */
    fun erApi(text: String): UsdTable {
        val o = obj(text)
        if (o.optString("result") != "success") throw MarketsError("Rates unavailable (${o.optString("error-type", "error")})")
        if (o.optString("base_code") != "USD") throw MarketsError("Unexpected base")
        val r = o.optJSONObject("rates") ?: throw MarketsError("No rates")
        val rates = r.keys().asSequence().mapNotNull { k ->
            r.optDouble(k, Double.NaN).takeIf { !it.isNaN() && it > 0 }?.let { k.uppercase() to it }
        }.toMap()
        if (rates.isEmpty()) throw MarketsError("No rates")
        return UsdTable(rates, o.optLong("time_last_update_unix") * 1000L)
    }

    /** currency-api: {"date":"2026-12-23","usd":{"aed":3.6725,"xau":0.000278…,"btc":2.1e-05,…}} (time = 00:00 UTC of date). */
    fun currencyApi(text: String): UsdTable {
        val o = obj(text)
        val date = o.optString("date")
        val day = runCatching { LocalDate.parse(date) }.getOrElse { throw MarketsError("No date") }
        val r = o.optJSONObject("usd") ?: throw MarketsError("No rates")
        val rates = r.keys().asSequence().mapNotNull { k ->
            r.optDouble(k, Double.NaN).takeIf { !it.isNaN() && it > 0 }?.let { k.uppercase() to it }
        }.toMap()
        if (rates.isEmpty()) throw MarketsError("No rates")
        return UsdTable(rates, day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), date)
    }

    /** CoinGecko simple/price: {"bitcoin":{"usd":48415,"usd_24h_change":2.37,"last_updated_at":1798116116},…} */
    fun coinGecko(text: String): Map<String, CoinPrice> {
        val o = obj(text)
        return listOf("bitcoin", "ethereum").mapNotNull { id ->
            val c = o.optJSONObject(id) ?: return@mapNotNull null
            val usd = c.optDouble("usd", Double.NaN).takeIf { !it.isNaN() && it > 0 } ?: return@mapNotNull null
            val ch = c.optDouble("usd_24h_change", Double.NaN).takeIf { !it.isNaN() && it > -100 }
            id to CoinPrice(usd, ch, c.optLong("last_updated_at") * 1000L)
        }.toMap().ifEmpty { throw MarketsError("No crypto prices") }
    }

    /** Yahoo chart: chart.result[0].meta.{regularMarketPrice, chartPreviousClose, regularMarketTime}. */
    fun yahooChart(text: String): Quote {
        val o = obj(text)
        val meta = o.optJSONObject("chart")?.optJSONArray("result")?.optJSONObject(0)?.optJSONObject("meta")
            ?: throw MarketsError("No chart")
        val price = sane(meta.optDouble("regularMarketPrice", Double.NaN), "Brent")
        val prev = meta.optDouble("chartPreviousClose", Double.NaN).takeIf { !it.isNaN() && it > 0 }
        return Quote(price, prev, meta.optLong("regularMarketTime") * 1000L, MarketSource.YAHOO, prev?.let { MarketSource.YAHOO })
    }
}
