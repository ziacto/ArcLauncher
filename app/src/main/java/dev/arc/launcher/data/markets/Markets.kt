package dev.arc.launcher.data.markets

import android.content.Context
import android.telephony.TelephonyManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.Currency
import java.util.Locale

/**
 * Public entry point of the Markets card (gold, silver, FX, optional Brent and crypto).
 *
 * Wiring for the Learn hub / orchestrator:
 *  - UI: `dev.arc.launcher.ui.markets.MarketsCard()` - self-loading compact card; tap opens the detail sheet with
 *    the settings list. Drop it into a Column (e.g. the Today tab); it needs LocalArc (LocalSkin optional).
 *  - Data: `Markets.today(context)` - suspend; returns the cached snapshot when younger than [TTL_MS] (3 h), else
 *    fetches (≈4-6 small HTTPS requests), falling back to the stale cache when offline. Never throws for network
 *    problems: failures surface as [MarketsSnapshot.errors] / [MarketsSnapshot.stale].
 *  - Background: `Markets.prefetch(context)` - suspend; refreshes only when the cache is older than [TTL_MS], so it
 *    is safe to call from the hub's periodic prefetch (respect its offline / battery / metered checks first).
 *    `Markets.prefetchInBackground(context)` is a fire-and-forget variant.
 *  - `Markets.cached(context)` - instant, no network; for a first frame.
 */
object Markets {
    /** Refresh at most every ~3 hours (FX sources update once a day; ExchangeRate-API asks for ≤ 1 request/hour). */
    const val TTL_MS = 3L * 60 * 60 * 1000
    /** After a failed fetch, don't retry for this long (unless forced). */
    const val RETRY_AFTER_FAIL_MS = 15L * 60 * 1000
    /** A manual refresh still never hits the network more often than this. */
    const val FORCE_MIN_GAP_MS = 10L * 60 * 1000
    private const val TAG = "Markets"

    /** Network seam; tests swap in fixtures. */
    @Volatile var transport: MarketsTransport = MarketsHttp.default

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun settings(context: Context) = MarketsSettings(context.applicationContext)

    fun repository(context: Context) = MarketsRepository(transport, MarketsCache(File(context.applicationContext.cacheDir, "markets/snapshot.json")))

    /** Today's indicative prices for the user's settings (see class doc). */
    suspend fun today(context: Context, force: Boolean = false): MarketsSnapshot =
        repository(context).load(settings(context).prefs(), force)

    /** Background refresh: fetches only when the cache is stale. Returns true when fresh data was stored. */
    suspend fun prefetch(context: Context): Boolean = runCatching {
        val repo = repository(context)
        val prefs = settings(context).prefs()
        if (repo.isFresh(prefs)) return false
        !repo.load(prefs).stale
    }.onFailure { Log.w(TAG, "prefetch failed: ${it.message}") }.getOrDefault(false)

    /** Fire-and-forget [prefetch] on a background dispatcher. */
    fun prefetchInBackground(context: Context): Job = scope.launch { prefetch(context.applicationContext) }

    /** Last stored snapshot shaped for the current settings, without touching the network. */
    fun cached(context: Context): MarketsSnapshot? = repository(context).let { r -> r.cachedView(settings(context).prefs()) }

    /** The user's currency: settings override, else network/SIM country, else the locale; "USD" as a last resort. */
    fun localCurrency(context: Context): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        return currencyFor(
            listOf(
                runCatching { tm?.networkCountryIso }.getOrNull(),
                runCatching { tm?.simCountryIso }.getOrNull(),
                Locale.getDefault().country,
            )
        )
    }

    /** First country (ISO 3166 alpha-2) that maps to a currency. */
    fun currencyFor(countries: List<String?>): String {
        for (cc in countries) {
            val code = cc?.trim()?.uppercase()?.takeIf { it.length == 2 } ?: continue
            val cur = runCatching { Currency.getInstance(Locale("", code))?.currencyCode }.getOrNull()
            if (cur != null && cur != "XXX") return cur
        }
        return "USD"
    }

    /** Currencies offered in the FX settings list (local one excluded when shown). */
    val MAJORS = listOf(
        "USD", "EUR", "GBP", "INR", "PKR", "SAR", "PHP", "EGP", "BDT", "LKR", "NPR",
        "CNY", "JPY", "CAD", "AUD", "CHF", "KWD", "QAR", "OMR", "BHD", "AED",
    )

    /** Default FX rows for a local currency: the big UAE expat/remittance set, minus the local one. */
    fun defaultFx(local: String): List<String> =
        (listOf("USD", "EUR", "GBP", "INR", "PKR", "PHP") + if (local == "USD" || local == "EUR" || local == "GBP") listOf("AED") else emptyList())
            .filter { it != local }
}

// ------------------------------------------------------------------------------------------------ settings

/** What the user picked in the card's settings list. Gold is always shown. */
data class MarketsPrefs(
    val local: String,
    val silver: Boolean = true,
    val oil: Boolean = false,
    val crypto: Boolean = false,
    val fx: List<String> = Markets.defaultFx(local),
    /**
     * "More markets (unofficial source)": the user's opt-in to sources without a public licence (today Yahoo Finance's
     * chart endpoint, the only key-less Brent feed). Off by default; Brent is fetched and shown only when this is on.
     */
    val moreMarkets: Boolean = false,
) {
    /** Brent is asked for and the unofficial source allowed. */
    val brent: Boolean get() = oil && moreMarkets
}

class MarketsSettings(private val context: Context) {
    private val sp = context.getSharedPreferences("markets", Context.MODE_PRIVATE)

    fun prefs(): MarketsPrefs {
        val local = sp.getString(K_LOCAL, null)?.takeIf { it.length == 3 } ?: Markets.localCurrency(context)
        val fx = sp.getString(K_FX, null)?.split(',')?.map { it.trim() }?.filter { it.length == 3 }
        return MarketsPrefs(
            local = local,
            silver = sp.getBoolean(K_SILVER, true),
            oil = sp.getBoolean(K_OIL, false),
            crypto = sp.getBoolean(K_CRYPTO, false),
            fx = fx ?: Markets.defaultFx(local),
            moreMarkets = sp.getBoolean(K_MORE_MARKETS, false),
        )
    }

    fun setSilver(on: Boolean) = sp.edit().putBoolean(K_SILVER, on).apply()
    fun setOil(on: Boolean) = sp.edit().putBoolean(K_OIL, on).apply()
    fun setCrypto(on: Boolean) = sp.edit().putBoolean(K_CRYPTO, on).apply()

    /** The unofficial-source opt-in; turning it on also shows Brent (its only use today), turning it off hides it. */
    fun setMoreMarkets(on: Boolean) = sp.edit().putBoolean(K_MORE_MARKETS, on).putBoolean(K_OIL, on).apply()
    fun setFx(codes: List<String>) = sp.edit().putString(K_FX, codes.distinct().joinToString(",")).apply()

    /** Override the detected currency (null = detect again). */
    fun setLocal(code: String?) = sp.edit().apply { if (code == null) remove(K_LOCAL) else putString(K_LOCAL, code) }.apply()

    fun toggleFx(code: String) {
        val cur = prefs().fx
        setFx(if (code in cur) cur - code else cur + code)
    }

    private companion object {
        const val K_LOCAL = "local"
        const val K_SILVER = "silver"
        const val K_OIL = "oil"
        const val K_CRYPTO = "crypto"
        const val K_MORE_MARKETS = "more_markets_unofficial"
        const val K_FX = "fx"
    }
}

// ------------------------------------------------------------------------------------------------ cache

/** One tiny JSON file (~1 KB): the last good snapshot plus the time of the last network attempt. */
class MarketsCache(private val file: File) {
    @Synchronized
    fun read(): Pair<MarketsSnapshot?, Long> {
        if (!file.isFile) return null to 0L
        return runCatching {
            val o = JSONObject(file.readText())
            (o.optJSONObject("snap")?.let(MarketsCodec::decode)) to o.optLong("attempt")
        }.getOrElse { file.delete(); null to 0L }
    }

    @Synchronized
    fun write(snapshot: MarketsSnapshot?, attempt: Long) {
        file.parentFile?.mkdirs()
        val o = JSONObject().put("attempt", attempt).putOpt("snap", snapshot?.let(MarketsCodec::encode))
        val tmp = File(file.path + ".tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}

object MarketsCodec {
    fun encode(s: MarketsSnapshot): JSONObject = JSONObject()
        .put("local", s.local)
        .put("rates", JSONObject(s.usdRates as Map<*, *>))
        .put("fxAt", s.fxAt).putOpt("fxSrc", s.fxSource?.name)
        .putOpt("gold", s.gold?.let(::q)).putOpt("silver", s.silver?.let(::q)).putOpt("brent", s.brent?.let(::q))
        .putOpt("btc", s.bitcoin?.let(::q)).putOpt("eth", s.ether?.let(::q))
        .put("fx", JSONArray(s.fxCodes))
        .put("at", s.fetchedAt)
        .put("errors", JSONArray(s.errors))

    fun decode(o: JSONObject): MarketsSnapshot {
        val r = o.optJSONObject("rates") ?: JSONObject()
        return MarketsSnapshot(
            local = o.getString("local"),
            usdRates = r.keys().asSequence().associateWith { r.getDouble(it) },
            fxAt = o.optLong("fxAt"),
            fxSource = o.optString("fxSrc").let { n -> MarketSource.entries.firstOrNull { it.name == n } },
            gold = o.optJSONObject("gold")?.let(::qOf),
            silver = o.optJSONObject("silver")?.let(::qOf),
            brent = o.optJSONObject("brent")?.let(::qOf),
            bitcoin = o.optJSONObject("btc")?.let(::qOf),
            ether = o.optJSONObject("eth")?.let(::qOf),
            fxCodes = o.optJSONArray("fx")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            fetchedAt = o.getLong("at"),
            errors = o.optJSONArray("errors")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
        )
    }

    private fun q(x: Quote) = JSONObject().put("usd", x.usd).putOpt("prev", x.prevUsd).put("at", x.at)
        .put("src", x.source.name).putOpt("prevSrc", x.prevSource?.name)

    private fun qOf(o: JSONObject) = Quote(
        usd = o.getDouble("usd"),
        prevUsd = if (o.has("prev")) o.getDouble("prev") else null,
        at = o.getLong("at"),
        source = MarketSource.valueOf(o.getString("src")),
        prevSource = o.optString("prevSrc").takeIf { it.isNotEmpty() }?.let { MarketSource.valueOf(it) },
    )
}

// ------------------------------------------------------------------------------------------------ repository

/**
 * Fetch / fallback / cache logic, independent of Android (transport, cache and clock are injected).
 *
 * Fallback order (first that works wins):
 *  gold/silver  gold-api.com  →  currency-api daily (Pages → jsDelivr)
 *  FX           open.er-api   →  currency-api daily (Pages → jsDelivr)   [pegged currencies always use the peg]
 *  crypto       CoinGecko     →  gold-api.com BTC/ETH
 *  Brent        Yahoo query1  →  Yahoo query2
 *  reference for the change arrow: the currency-api daily snapshot (previous day's fix); CoinGecko's own 24 h change;
 *  Yahoo's previous close.
 * Values that fail keep the last cached value (still listed in errors); if nothing at all can be fetched the stale
 * cache is returned with stale = true.
 */
class MarketsRepository(
    private val transport: MarketsTransport,
    private val cache: MarketsCache,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val tag = "Markets"

    /** True when the cache is younger than the TTL and holds everything [prefs] asks for. */
    fun isFresh(prefs: MarketsPrefs): Boolean {
        val snap = cache.read().first ?: return false
        val age = clock() - snap.fetchedAt
        return age in 0 until Markets.TTL_MS && covers(snap, prefs)
    }

    fun cachedView(prefs: MarketsPrefs): MarketsSnapshot? = cache.read().first?.let { view(it, prefs, stale = clock() - it.fetchedAt >= Markets.TTL_MS) }

    suspend fun load(prefs: MarketsPrefs, force: Boolean = false): MarketsSnapshot = withContext(Dispatchers.IO) {
        val (cached, lastAttempt) = cache.read()
        val now = clock()
        val age = cached?.let { now - it.fetchedAt } ?: Long.MAX_VALUE
        val covered = cached != null && covers(cached, prefs)
        if (covered && age in 0 until Markets.TTL_MS && (!force || age < Markets.FORCE_MIN_GAP_MS)) {
            return@withContext view(cached!!, prefs, stale = false)
        }
        if (covered && !force && now - lastAttempt in 0 until Markets.RETRY_AFTER_FAIL_MS) {
            return@withContext view(cached!!, prefs, stale = true)
        }
        val fresh = runCatching { fetch(prefs, cached) }.onFailure { Log.w(tag, "fetch failed: ${it.message}") }.getOrNull()
        if (fresh == null) {
            cache.write(cached, now)
            return@withContext cached?.let { view(it, prefs, stale = true) }
                ?: empty(prefs, now, listOf("Prices unavailable — check the connection"))
        }
        cache.write(fresh, now)
        view(fresh, prefs, stale = false)
    }

    private fun covers(s: MarketsSnapshot, p: MarketsPrefs): Boolean =
        s.local == p.local && s.gold != null && (!p.silver || s.silver != null) &&
            (!p.brent || s.brent != null) && (!p.crypto || s.bitcoin != null || s.ether != null) &&
            p.fx.all { it == p.local || it in s.usdRates || it in MarketMath.PEGS }

    /** Shapes stored data for the settings: FX rows in the chosen order, opt-in values dropped when off. */
    private fun view(s: MarketsSnapshot, p: MarketsPrefs, stale: Boolean) = s.copy(
        fxCodes = p.fx.filter { it != s.local },
        silver = s.silver.takeIf { p.silver },
        brent = s.brent.takeIf { p.brent },
        bitcoin = s.bitcoin.takeIf { p.crypto },
        ether = s.ether.takeIf { p.crypto },
        stale = stale,
    )

    private fun empty(p: MarketsPrefs, now: Long, errors: List<String>) = MarketsSnapshot(
        local = p.local, usdRates = emptyMap(), fxAt = 0, fxSource = null, gold = null, silver = null,
        fxCodes = emptyList(), fetchedAt = now, stale = true, errors = errors,
    )

    private fun get(url: String): String = String(transport.get(url, MarketsHttp.MAX_BYTES), Charsets.UTF_8)

    /** First URL that answers and parses. */
    private fun <T> firstOf(urls: List<String>, parse: (String) -> T): T {
        var last: Throwable? = null
        for (u in urls) {
            try { return parse(get(u)) } catch (e: Exception) { last = e }
        }
        throw last ?: MarketsError("No source")
    }

    private suspend fun fetch(p: MarketsPrefs, cached: MarketsSnapshot?): MarketsSnapshot? = coroutineScope {
        val errors: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val now = clock()
        fun <T> attempt(label: String, block: () -> T): T? =
            runCatching(block).onFailure { errors += "$label unavailable"; Log.i(tag, "$label: ${it.message}") }.getOrNull()

        // Independent requests in parallel.
        val daily = async { runCatching { firstOf(MarketsUrls.currencyApi(), MarketsParse::currencyApi) }.getOrNull() }
        val er = async { runCatching { MarketsParse.erApi(get(MarketsUrls.ER_API)) }.getOrNull() }
        val goldSpot = async { runCatching { MarketsParse.goldApi(get(MarketsUrls.goldApi("XAU")), "XAU") }.getOrNull() }
        val silverSpot = async { if (p.silver) runCatching { MarketsParse.goldApi(get(MarketsUrls.goldApi("XAG")), "XAG") }.getOrNull() else null }
        val coins = async { if (p.crypto) runCatching { MarketsParse.coinGecko(get(MarketsUrls.COINGECKO)) }.getOrNull() else null }
        val brent = async { if (p.brent) attempt("Brent") { firstOf(MarketsUrls.YAHOO_BRENT, MarketsParse::yahooChart) } else null }

        val ref = daily.await()
        // Previous-day reference for a daily price taken from [ref] itself (only needed on the fallback path).
        val refPrev by lazy {
            ref?.date?.let { d -> runCatching { LocalDate.parse(d).minusDays(1).toString() }.getOrNull() }
                ?.let { d -> runCatching { firstOf(MarketsUrls.currencyApi(d), MarketsParse::currencyApi) }.getOrNull() }
        }

        /** Spot (live) price with the daily snapshot as reference, else the daily snapshot with the day before. */
        fun metal(code: String, spot: Spot?, label: String): Quote? = when {
            spot != null -> {
                val prev = ref?.takeIf { it.at <= spot.at && spot.at - it.at < 3 * DAY_MS }?.usdPrice(code)
                Quote(spot.usd, prev, spot.at, MarketSource.GOLD_API, prev?.let { MarketSource.CURRENCY_API })
            }
            ref?.usdPrice(code) != null -> Quote(ref.usdPrice(code)!!, refPrev?.usdPrice(code), ref.at, MarketSource.CURRENCY_API, MarketSource.CURRENCY_API)
            else -> { errors += "$label unavailable"; null }
        }

        val freshGold = metal("XAU", goldSpot.await(), "Gold")
        val gold = freshGold ?: cached?.gold
        val silver = if (p.silver) metal("XAG", silverSpot.await(), "Silver") ?: cached?.silver else null

        val fxTable = er.await()?.let { it to MarketSource.ER_API } ?: ref?.let { it to MarketSource.CURRENCY_API }
        if (fxTable == null) errors += "Exchange rates unavailable"
        val keep = (Markets.MAJORS + p.fx + p.local + "USD").toSet()
        val rates = fxTable?.first?.rates?.filterKeys { it in keep } ?: cached?.usdRates.orEmpty()

        var btc: Quote? = null
        var eth: Quote? = null
        if (p.crypto) {
            val cg = coins.await()
            if (cg != null) {
                fun cq(c: CoinPrice?) = c?.let { Quote(it.usd, it.change24hPct?.let { ch -> it.usd / (1 + ch / 100.0) }, it.at, MarketSource.COINGECKO, it.change24hPct?.let { MarketSource.COINGECKO }) }
                btc = cq(cg["bitcoin"]); eth = cq(cg["ethereum"])
            } else {
                fun gq(sym: String) = runCatching { MarketsParse.goldApi(get(MarketsUrls.goldApi(sym)), sym) }.getOrNull()?.let { s ->
                    val prev = ref?.takeIf { it.at <= s.at && s.at - it.at < 3 * DAY_MS }?.usdPrice(sym)
                    Quote(s.usd, prev, s.at, MarketSource.GOLD_API, prev?.let { MarketSource.CURRENCY_API })
                }
                btc = gq("BTC"); eth = gq("ETH")
                if (btc == null && eth == null) errors += "Crypto unavailable"
            }
            btc = btc ?: cached?.bitcoin
            eth = eth ?: cached?.ether
        }
        val oil = if (p.brent) brent.await() ?: cached?.brent else null

        // Nothing new from any core source: report failure so the caller marks the cached copy as stale.
        if (freshGold == null && fxTable == null) return@coroutineScope null
        MarketsSnapshot(
            local = p.local,
            usdRates = rates,
            fxAt = fxTable?.first?.at ?: cached?.fxAt ?: 0L,
            fxSource = fxTable?.second ?: cached?.fxSource,
            gold = gold, silver = silver, brent = oil, bitcoin = btc, ether = eth,
            fxCodes = p.fx,
            fetchedAt = now,
            errors = errors.distinct(),
        )
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
