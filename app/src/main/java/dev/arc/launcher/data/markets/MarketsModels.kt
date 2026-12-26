package dev.arc.launcher.data.markets

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/*
 * Models and pure maths for the "Markets" card of the Learn & Help hub: gold/silver per gram in the user's currency,
 * karat prices, FX rows and optional Brent/crypto. Everything here is indicative market data, never shop prices.
 */

/** Where a value came from, with the credit line the card must show and the page it links to. */
enum class MarketSource(val credit: String, val url: String) {
    /** gold-api.com: free real-time metal/crypto spot, no key (site: "free, up to 6 requests per second"). */
    GOLD_API("Metals by gold-api.com", "https://gold-api.com"),
    /** open.er-api.com: free daily FX, no key; its terms REQUIRE this attribution link. */
    ER_API("Rates By Exchange Rate API", "https://www.exchangerate-api.com"),
    /** fawazahmed0 currency-api: free daily snapshot (CC0), no key, no rate limit; also our previous-day reference. */
    CURRENCY_API("Daily reference: fawazahmed0 currency-api", "https://github.com/fawazahmed0/exchange-api"),
    /** CoinGecko public API: free tier, rate limited; attribution required ("Data provided by CoinGecko"). */
    COINGECKO("Data provided by CoinGecko", "https://www.coingecko.com"),
    /** Yahoo Finance chart endpoint (unofficial, personal use): Brent futures BZ=F. Opt-in only. */
    YAHOO("Brent via Yahoo Finance", "https://finance.yahoo.com/quote/BZ%3DF/"),
    /** Fixed official peg (e.g. AED 3.6725 per USD, Central Bank of the UAE). */
    PEG("Official USD peg", "https://www.centralbank.ae"),
}

/** One price in US dollars (per troy ounce for metals, per barrel for Brent, per coin for crypto). */
data class Quote(
    val usd: Double,
    /** Reference price for the change arrow (previous close / previous daily fix / 24 h ago), or null. */
    val prevUsd: Double? = null,
    /** When the price was observed, epoch ms. */
    val at: Long,
    val source: MarketSource,
    /** Where [prevUsd] came from (may differ from [source]). */
    val prevSource: MarketSource? = null,
) {
    /** Percentage change vs [prevUsd], or null when there is no usable reference. */
    val changePct: Double? get() = prevUsd?.takeIf { it > 0 }?.let { (usd - it) / it * 100.0 }
}

/** Gold karats with their purity (fraction of pure gold). 24K is priced as pure gold (the market price). */
enum class Karat(val label: String, val purity: Double) {
    K24("24K", 1.0),
    K22("22K", 0.916),
    K21("21K", 0.875),
    K18("18K", 0.75),
}

/** One FX row: how many units of the local currency one unit of [code] buys. */
data class FxRow(val code: String, val localPerUnit: Double, val local: String) {
    /**
     * Human direction: "1 USD = 3.6725 AED" when [code] is the stronger currency, otherwise
     * "1 AED = 25.30 INR" (how UAE remittance counters quote weaker currencies).
     */
    val text: String
        get() = if (localPerUnit >= 0.5) "1 $code = ${MarketsFormat.rate(localPerUnit)} $local"
        else "1 $local = ${MarketsFormat.rate(1.0 / localPerUnit)} $code"

    val speech: String
        get() = if (localPerUnit >= 0.5) "One ${MarketsFormat.name(code)} is ${MarketsFormat.rate(localPerUnit)} ${MarketsFormat.plural(local)}"
        else "One ${MarketsFormat.name(local)} is ${MarketsFormat.rate(1.0 / localPerUnit)} ${MarketsFormat.plural(code)}"
}

object MarketMath {
    /** Grams in one troy ounce (exact by definition). */
    const val TROY_OUNCE_GRAMS = 31.1034768

    /** Currencies with a fixed official USD peg: local units per USD. Used instead of a fetched rate. */
    val PEGS: Map<String, Double> = mapOf(
        "AED" to 3.6725, // Central Bank of the UAE, since 1997
        "SAR" to 3.75,
        "QAR" to 3.64,
        "BHD" to 0.376,
        "OMR" to 0.3845,
        "JOD" to 0.709,
    )

    /** Local currency per gram for a USD-per-troy-ounce price: AED/g = USD/oz × 3.6725 / 31.1034768. */
    fun perGram(usdPerOz: Double, usdToLocal: Double): Double = usdPerOz * usdToLocal / TROY_OUNCE_GRAMS

    /** Price per gram of [karat] gold from the 24K (pure) per-gram price. */
    fun karat(perGram24: Double, karat: Karat): Double = perGram24 * karat.purity

    /** Local units per 1 USD: the peg when there is one, else the fetched rate (units per USD). */
    fun usdToLocal(local: String, usdRates: Map<String, Double>): Double? =
        PEGS[local] ?: if (local == "USD") 1.0 else usdRates[local]?.takeIf { it > 0 }

    /** Local units per one unit of [code]: (local per USD) / ([code] per USD). */
    fun localPer(code: String, local: String, usdRates: Map<String, Double>): Double? {
        val l = usdToLocal(local, usdRates) ?: return null
        val c = usdToLocal(code, usdRates) ?: return null
        return l / c
    }
}

/**
 * What the card shows. Prices are stored in USD so one fetch serves any local currency; the per-gram and FX values are
 * computed on read. Null quotes were not requested (opt-in off) or could not be fetched (see [errors]).
 */
data class MarketsSnapshot(
    /** ISO 4217 code of the user's currency, e.g. "AED". */
    val local: String,
    /** Units of X per 1 USD for the currencies we keep (USD itself = 1). */
    val usdRates: Map<String, Double>,
    val fxAt: Long,
    val fxSource: MarketSource?,
    val gold: Quote?,
    val silver: Quote?,
    val brent: Quote? = null,
    val bitcoin: Quote? = null,
    val ether: Quote? = null,
    /** FX rows to show, in order (local currency excluded). */
    val fxCodes: List<String> = emptyList(),
    /** When this data was fetched (epoch ms). */
    val fetchedAt: Long,
    /** True when the network failed and this is an older cached copy. */
    val stale: Boolean = false,
    /** Short, user-safe notes about values that could not be fetched. */
    val errors: List<String> = emptyList(),
) {
    /** Local units per USD (peg when pegged), or null when no rate is known. */
    val usdToLocal: Double? get() = MarketMath.usdToLocal(local, usdRates)
    val pegged: Boolean get() = local in MarketMath.PEGS

    fun goldPerGram(k: Karat = Karat.K24): Double? {
        val g = gold ?: return null
        val r = usdToLocal ?: return null
        return MarketMath.karat(MarketMath.perGram(g.usd, r), k)
    }

    fun silverPerGram(): Double? {
        val s = silver ?: return null
        val r = usdToLocal ?: return null
        return MarketMath.perGram(s.usd, r)
    }

    /** Crypto / oil in local currency (USD × rate). */
    fun inLocal(q: Quote?): Double? = q?.let { v -> usdToLocal?.let { v.usd * it } }

    val fxRows: List<FxRow>
        get() = fxCodes.filter { it != local }.mapNotNull { code ->
            MarketMath.localPer(code, local, usdRates)?.let { FxRow(code, it, local) }
        }

    val hasAnything: Boolean get() = gold != null || silver != null || fxRows.isNotEmpty() || brent != null || bitcoin != null || ether != null

    /** Time of the freshest quote (for "Prices at 16:42"). */
    val quoteAt: Long get() = listOfNotNull(gold?.at, silver?.at).maxOrNull() ?: fxAt

    /** Every credit the card must show for the values it carries. */
    val sources: List<MarketSource>
        get() = buildList {
            listOfNotNull(gold, silver, brent, bitcoin, ether).forEach { q -> add(q.source); q.prevSource?.let(::add) }
            if (fxRows.isNotEmpty() || (gold != null || silver != null) && !pegged && local != "USD") fxSource?.let(::add)
            if (pegged) add(MarketSource.PEG)
        }.distinct().sortedBy { it.ordinal }

    /** What "Read aloud" says. */
    fun speech(): String = buildString {
        val cur = MarketsFormat.plural(local)
        goldPerGram(Karat.K24)?.let { g24 ->
            append("Gold, 24 karat: ${MarketsFormat.money(g24)} $cur per gram")
            gold?.changePct?.let { append(", ${MarketsFormat.changeWords(it)}") }
            append(". 22 karat: ${MarketsFormat.money(goldPerGram(Karat.K22)!!)} $cur per gram. ")
        }
        silverPerGram()?.let { append("Silver: ${MarketsFormat.money(it)} $cur per gram. ") }
        fxRows.forEach { append(it.speech).append(". ") }
        brent?.let { append("Brent crude: ${MarketsFormat.money(it.usd)} US dollars a barrel. ") }
        bitcoin?.let { append("Bitcoin: ${MarketsFormat.whole(it.usd)} US dollars. ") }
        ether?.let { append("Ether: ${MarketsFormat.whole(it.usd)} US dollars. ") }
        append(DISCLAIMER_SPOKEN)
    }.trim()

    companion object {
        const val DISCLAIMER = "Indicative — may be delayed; not shop prices or financial advice."
        const val GRAM_NOTE = "Market price per gram. Jewellery shops add making charges and VAT; there is no free official feed of shop rates."
        const val DISCLAIMER_SPOKEN = "These are indicative market prices and may be delayed. They are not shop prices or financial advice."
    }
}

object MarketsFormat {
    private fun fmt(pattern: String, v: Double) = String.format(Locale.US, pattern, v)

    /** 429.66 / 4,296.56 */
    fun money(v: Double): String = fmt("%,.2f", v)

    /** 177,803 for large numbers, 1,565.85 otherwise. */
    fun whole(v: Double): String = if (abs(v) >= 10_000) fmt("%,.0f", v) else money(v)

    /** FX rates: 4 decimals below 10 (3.6725), 2 above (25.30, 276.59). */
    fun rate(v: Double): String = if (v < 10) fmt("%.4f", v) else fmt("%,.2f", v)

    /** "▲ 1.37%" / "▼ 0.42%" / "• 0.00%". */
    fun change(pct: Double): String = when {
        pct >= 0.005 -> "▲ " + fmt("%.2f", pct) + "%"
        pct <= -0.005 -> "▼ " + fmt("%.2f", -pct) + "%"
        else -> "• 0.00%"
    }

    fun changeWords(pct: Double): String = when {
        pct >= 0.005 -> "up ${fmt("%.1f", pct)} percent"
        pct <= -0.005 -> "down ${fmt("%.1f", -pct)} percent"
        else -> "unchanged"
    }

    fun time(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.US).withZone(zone).format(Instant.ofEpochMilli(epochMs))

    private val NAMES = mapOf(
        "AED" to "dirham", "USD" to "US dollar", "EUR" to "euro", "GBP" to "British pound", "INR" to "Indian rupee",
        "PKR" to "Pakistani rupee", "SAR" to "Saudi riyal", "PHP" to "Philippine peso", "EGP" to "Egyptian pound",
        "BDT" to "taka", "LKR" to "Sri Lankan rupee", "NPR" to "Nepalese rupee", "CNY" to "yuan", "JPY" to "yen",
        "QAR" to "Qatari riyal", "KWD" to "Kuwaiti dinar", "OMR" to "Omani rial", "BHD" to "Bahraini dinar",
    )
    private val INVARIANT = setOf("taka", "yuan", "yen")

    /** Spoken currency name (singular); falls back to the code. */
    fun name(code: String): String = NAMES[code] ?: code

    /** Spoken plural: "dirhams", "Indian rupees", "yen". */
    fun plural(code: String): String = NAMES[code]?.let { if (it in INVARIANT) it else it + "s" } ?: code
}
