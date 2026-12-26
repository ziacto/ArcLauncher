package dev.arc.launcher.data.ai

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** What an AI call was for. Usage and cost are broken down by these. */
enum class UsageFeature(val label: String) {
    CHAT("Chat with $MUSE_NAME"),
    AGENT("Phone tasks (agent)"),
    EXPLAIN("Explain the screen"),
    CAMERA("Camera explain"),
    LEARN_SUMMARY("Learn summaries"),
    VOICE_CLOUD("Premium voice"),
    SETUP("Setup checks"),
    OTHER("Other"),
    ;

    companion object {
        /**
         * Best guess at which feature is creating a client, from the caller's stack (callers that don't pass a feature
         * explicitly). The class names it matches are kept in release builds (proguard-rules.pro).
         */
        fun infer(stack: Array<StackTraceElement> = Throwable().stackTrace): UsageFeature {
            for (f in stack) {
                val c = f.className
                if (!c.startsWith("dev.arc.launcher.")) continue
                if (c.startsWith("dev.arc.launcher.data.ai.LlmClient") || c.startsWith("dev.arc.launcher.data.ai.UsageFeature")) continue
                val m = f.methodName
                when {
                    "AgentController" in c -> return if ("explain" in c || m == "explain") EXPLAIN else AGENT
                    "ScreenExplainer" in c -> return EXPLAIN
                    "CameraExplainer" in c || ".vision." in c || ".camera." in c -> return CAMERA
                    ".learn." in c -> return LEARN_SUMMARY
                    "AiSettingsScreen" in c || "OpenCodeConnect" in c -> return SETUP
                    ".agent." in c -> return AGENT
                    "Muse" in c -> return CHAT
                }
            }
            return OTHER
        }
    }
}

/** Tokens one call used. [inputTokens] includes [cachedTokens] (prompt tokens served from the provider's cache). */
data class Usage(val inputTokens: Long = 0, val outputTokens: Long = 0, val cachedTokens: Long = 0) {
    operator fun plus(o: Usage) = Usage(inputTokens + o.inputTokens, outputTokens + o.outputTokens, cachedTokens + o.cachedTokens)

    companion object {
        /** OpenAI-style `usage` (Chat Completions, OpenCode, OpenRouter…): prompt_tokens includes cached ones. */
        fun fromOpenAi(u: JSONObject?): Usage? {
            if (u == null || !(u.has("prompt_tokens") || u.has("completion_tokens"))) return null
            return Usage(
                u.optLong("prompt_tokens"),
                u.optLong("completion_tokens"),
                u.optJSONObject("prompt_tokens_details")?.optLong("cached_tokens") ?: u.optLong("cached_tokens"),
            )
        }

        /** Anthropic `usage` (message_start / message_delta): input_tokens excludes cache reads and writes. */
        fun fromAnthropic(u: JSONObject?): Usage? {
            if (u == null) return null
            val read = u.optLong("cache_read_input_tokens")
            return Usage(u.optLong("input_tokens") + read + u.optLong("cache_creation_input_tokens"), u.optLong("output_tokens"), read)
        }

        /** Gemini `usageMetadata` (each streamed chunk repeats the running totals). */
        fun fromGemini(u: JSONObject?): Usage? {
            if (u == null) return null
            return Usage(
                u.optLong("promptTokenCount"),
                u.optLong("candidatesTokenCount") + u.optLong("thoughtsTokenCount"),
                u.optLong("cachedContentTokenCount"),
            )
        }

        /** Ollama's final NDJSON line. */
        fun fromOllama(o: JSONObject): Usage? =
            if (o.has("prompt_eval_count") || o.has("eval_count")) Usage(o.optLong("prompt_eval_count"), o.optLong("eval_count")) else null
    }
}

/** US dollars per 1M tokens. [cachedPer1M] applies to cached prompt tokens. */
data class Price(val inputPer1M: Double, val outputPer1M: Double, val cachedPer1M: Double = inputPer1M) {
    fun cost(u: Usage): Double {
        val fresh = (u.inputTokens - u.cachedTokens).coerceAtLeast(0)
        return (fresh * inputPer1M + u.cachedTokens * cachedPer1M + u.outputTokens * outputPer1M) / 1_000_000.0
    }

    /** "0.12 / 0.48 / 0.0024" (input / output / cached). */
    fun format() = listOf(inputPer1M, outputPer1M, cachedPer1M).joinToString(" / ") { num(it) }

    companion object {
        /** "in / out" or "in / out / cached"; null when it doesn't parse. */
        fun parse(s: String): Price? {
            val p = s.split('/', ',').map { it.trim().removePrefix("$").toDoubleOrNull() }
            if (p.size !in 2..3 || p.any { it == null || it < 0 || it > 10_000 }) return null
            return Price(p[0]!!, p[1]!!, p.getOrNull(2) ?: p[0]!!)
        }

        internal fun num(d: Double): String = java.math.BigDecimal(d).round(java.math.MathContext(4)).stripTrailingZeros().toPlainString()
    }
}

/** How a call is paid for. */
sealed interface Cost {
    /** Covered by a subscription (OpenCode Go): calls and tokens are counted, no money. */
    data object Included : Cost
    /** A model on the user's own computer. */
    data object Free : Cost
    data class Priced(val usd: Double) : Cost
    /** Pay-as-you-go, but no price is set for this model. */
    data object Unknown : Cost
}

/** Default prices (OpenCode Zen, per 1M tokens, from opencode.ai/docs/zen). Editable in settings. */
object PriceTable {
    val DEFAULTS: Map<String, Price> = linkedMapOf(
        "deepseek-v4.1-flash" to Price(0.12, 0.48, 0.0024),
        "deepseek-v4.1-flash-fast" to Price(0.60, 2.40, 0.012),
        "deepseek-v4-pro" to Price(1.74, 3.48, 0.145),
        "qwen3.8-flash" to Price(0.15, 0.47, 0.016),
        "qwen3.8-max" to Price(2.00, 6.00, 0.25),
    )

    /** Kokoro-82M on OpenCode Zen: $0.99 per 1M characters. */
    const val VOICE_PER_1M_CHARS = 0.99

    fun cost(provider: ProviderKind, model: String, usage: Usage, prices: Map<String, Price>): Cost = when (provider) {
        ProviderKind.OPENCODE_GO -> Cost.Included
        ProviderKind.OLLAMA_LAN -> Cost.Free
        else -> prices[model.lowercase()]?.let { Cost.Priced(it.cost(usage)) } ?: Cost.Unknown
    }

    /** Whether calls to [provider] can cost money beyond a subscription (free mode blocks every non-local call). */
    fun isLocal(provider: ProviderKind) = provider == ProviderKind.OLLAMA_LAN
}

/** Totals for one feature (or model) over a period. */
data class Tally(
    val calls: Long = 0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedTokens: Long = 0,
    val chars: Long = 0,
    val usd: Double = 0.0,
    /** Calls covered by a subscription. */
    val includedCalls: Long = 0,
    /** Pay-as-you-go calls with no price set (their cost is missing from [usd]). */
    val unpricedCalls: Long = 0,
) {
    val tokens get() = inputTokens + outputTokens

    operator fun plus(o: Tally) = Tally(
        calls + o.calls, inputTokens + o.inputTokens, outputTokens + o.outputTokens, cachedTokens + o.cachedTokens,
        chars + o.chars, usd + o.usd, includedCalls + o.includedCalls, unpricedCalls + o.unpricedCalls,
    )

    fun toJson(): JSONObject = JSONObject().put("c", calls).put("i", inputTokens).put("o", outputTokens).put("k", cachedTokens)
        .put("ch", chars).put("usd", usd).put("inc", includedCalls).put("unp", unpricedCalls)

    companion object {
        fun fromJson(j: JSONObject?) = if (j == null) Tally() else Tally(
            j.optLong("c"), j.optLong("i"), j.optLong("o"), j.optLong("k"), j.optLong("ch"), j.optDouble("usd", 0.0),
            j.optLong("inc"), j.optLong("unp"),
        )

        fun of(cost: Cost, usage: Usage?, chars: Long) = Tally(
            calls = 1,
            inputTokens = usage?.inputTokens ?: 0, outputTokens = usage?.outputTokens ?: 0, cachedTokens = usage?.cachedTokens ?: 0,
            chars = chars,
            usd = (cost as? Cost.Priced)?.usd ?: 0.0,
            includedCalls = if (cost == Cost.Included) 1 else 0,
            unpricedCalls = if (cost == Cost.Unknown) 1 else 0,
        )
    }
}

/** A period's usage: per feature and per model. */
data class Period(val byFeature: Map<UsageFeature, Tally>, val byModel: Map<String, Tally>) {
    val total: Tally get() = byFeature.values.fold(Tally()) { a, b -> a + b }

    /** Features by spend, then by calls. */
    fun top(n: Int = 3): List<Pair<UsageFeature, Tally>> =
        byFeature.entries.sortedWith(compareByDescending<Map.Entry<UsageFeature, Tally>> { it.value.usd }.thenByDescending { it.value.calls })
            .take(n).map { it.key to it.value }
}

/**
 * Counts every AI call and what it used, per feature, per day and per month, and estimates the cost. Also owns the
 * cost controls: free mode and the monthly budget cap. Stored in its own small prefs file ([FILE]), which the backup
 * rules exclude: usage is about this phone only. Never stores what was said, only counts.
 */
class UsageMeter(
    private val sp: SharedPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val _version = MutableStateFlow(0)
    /** Bumped on every change, so the settings screen can redraw. */
    val version: StateFlow<Int> = _version

    private fun date() = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
    private fun dayKey(d: LocalDate = date()) = "d:$d"
    private fun monthKey(d: LocalDate = date()) = "m:" + String.format(Locale.US, "%04d-%02d", d.year, d.monthValue)

    // ---- Recording ----

    /** One AI call by [feature] to [provider]'s [model] that used [usage] (null when the provider reported none). */
    fun record(feature: UsageFeature, provider: ProviderKind, model: String, usage: Usage?): Cost {
        val cost = PriceTable.cost(provider, model, usage ?: Usage(), prices())
        add(feature, model.lowercase().ifBlank { provider.name.lowercase() }, Tally.of(cost, usage, 0))
        return cost
    }

    /** One premium-voice request that spoke [chars] characters (billed per character, $0.99 per 1M on Zen). */
    fun recordVoice(model: String, chars: Int, feature: UsageFeature = UsageFeature.VOICE_CLOUD): Double {
        val usd = chars * voicePer1MChars / 1_000_000.0
        add(feature, model.lowercase(), Tally(calls = 1, chars = chars.toLong(), usd = usd))
        return usd
    }

    @Synchronized
    private fun add(feature: UsageFeature, model: String, t: Tally) {
        val dk = dayKey()
        val mk = monthKey()
        val day = load(dk)
        val month = load(mk)
        bump(day, "f", feature.name, t)
        bump(month, "f", feature.name, t)
        bump(month, "m", model, t)
        sp.edit {
            putString(dk, day.toString())
            putString(mk, month.toString())
            // Keep about five weeks of days and a year of months.
            sp.all.keys.filter { it.startsWith("d:") && it < "d:${date().minusDays(35)}" }.forEach { remove(it) }
            sp.all.keys.filter { it.startsWith("m:") && it < monthKey(date().minusMonths(12)) }.forEach { remove(it) }
        }
        _version.value++
    }

    private fun load(key: String) = runCatching { JSONObject(sp.getString(key, null) ?: "{}") }.getOrDefault(JSONObject())

    private fun bump(root: JSONObject, group: String, name: String, t: Tally) {
        val g = root.optJSONObject(group) ?: JSONObject().also { root.put(group, it) }
        g.put(name, (Tally.fromJson(g.optJSONObject(name)) + t).toJson())
    }

    // ---- Reading ----

    fun today(): Period = period(dayKey())
    fun month(): Period = period(monthKey())

    private fun period(key: String): Period {
        val root = load(key)
        val f = root.optJSONObject("f")
        val m = root.optJSONObject("m")
        return Period(
            byFeature = buildMap {
                f?.keys()?.forEach { k -> runCatching { UsageFeature.valueOf(k) }.getOrNull()?.let { put(it, Tally.fromJson(f.optJSONObject(k))) } }
            },
            byModel = buildMap { m?.keys()?.forEach { k -> put(k, Tally.fromJson(m.optJSONObject(k))) } },
        )
    }

    /** Wipes the counts (not the settings). */
    fun reset() {
        sp.edit { sp.all.keys.filter { it.startsWith("d:") || it.startsWith("m:") }.forEach { remove(it) } }
        _version.value++
    }

    // ---- Prices ----

    /** Price per model id (lowercase): the defaults with the user's edits on top. */
    fun prices(): Map<String, Price> {
        val out = LinkedHashMap(PriceTable.DEFAULTS)
        val o = runCatching { JSONObject(sp.getString(PRICES, null) ?: "{}") }.getOrDefault(JSONObject())
        o.keys().forEach { k ->
            val p = o.optJSONObject(k) ?: return@forEach
            out[k] = Price(p.optDouble("i", 0.0), p.optDouble("o", 0.0), p.optDouble("k", p.optDouble("i", 0.0)))
        }
        return out
    }

    fun setPrice(model: String, price: Price?) {
        val id = model.trim().lowercase().ifEmpty { return }
        val o = runCatching { JSONObject(sp.getString(PRICES, null) ?: "{}") }.getOrDefault(JSONObject())
        if (price == null) o.remove(id) else o.put(id, JSONObject().put("i", price.inputPer1M).put("o", price.outputPer1M).put("k", price.cachedPer1M))
        sp.edit { putString(PRICES, o.toString()) }
        _version.value++
    }

    var voicePer1MChars: Double
        get() = getDouble(VOICE_PRICE, PriceTable.VOICE_PER_1M_CHARS)
        set(v) { putDouble(VOICE_PRICE, v.coerceIn(0.0, 10_000.0)) }

    // ---- Cost controls ----

    /** No paid AI calls at all: instant commands, the phone voice and a model on the user's own computer only. */
    var freeMode: Boolean
        get() = sp.getBoolean(FREE_MODE, false)
        set(v) { sp.edit { putBoolean(FREE_MODE, v) }; _version.value++ }

    /** Monthly budget cap (estimated spend). Off by default. */
    var budgetOn: Boolean
        get() = sp.getBoolean(BUDGET_ON, false)
        set(v) { sp.edit { putBoolean(BUDGET_ON, v) }; _version.value++ }

    var budgetUsd: Double
        get() = getDouble(BUDGET_USD, 5.0)
        set(v) { putDouble(BUDGET_USD, v.coerceIn(0.0, 100_000.0)) }

    // Doubles are kept as text: a float would turn $0.99 into $0.9900000095.
    private fun getDouble(key: String, default: Double) = sp.getString(key, null)?.toDoubleOrNull() ?: default
    private fun putDouble(key: String, v: Double) { sp.edit { putString(key, v.toString()) }; _version.value++ }

    /** The cap is on and this month's estimated spend has reached it. */
    fun budgetReached(): Boolean = budgetOn && month().total.usd >= budgetUsd

    /** Free mode is in force: switched on, or the month's budget is used up. */
    fun freeModeActive(): Boolean = freeMode || budgetReached()

    /**
     * Why a call by [feature] to [provider] must not run, or null when it may. Local models are always allowed (they
     * cost nothing), and so are the setup checks the user starts by hand. The first refusals after the budget runs out
     * say so in full (for [NOTICE_WINDOW_MS], so an early start that is thrown away doesn't swallow the explanation);
     * later ones just say free mode is on.
     */
    fun refusal(provider: ProviderKind, feature: UsageFeature): AiError? {
        if (feature == UsageFeature.SETUP || PriceTable.isLocal(provider)) return null
        if (freeMode) return AiError.FreeMode()
        if (!budgetReached()) return null
        return if (budgetNoticeOpen()) AiError.BudgetReached(money(budgetUsd)) else AiError.FreeMode()
    }

    /** Whether the premium (cloud) voice may be used now. */
    fun cloudVoiceAllowed() = !freeModeActive()

    @Synchronized
    private fun budgetNoticeOpen(): Boolean {
        val mk = monthKey()
        val now = clock()
        val started = if (sp.getString(NOTICE_MONTH, null) == mk) sp.getLong(NOTICE_AT, 0L) else 0L
        if (started == 0L) {
            sp.edit { putString(NOTICE_MONTH, mk); putLong(NOTICE_AT, now) }
            return true
        }
        return now - started < NOTICE_WINDOW_MS
    }

    companion object {
        const val FILE = "arc_usage"
        private const val PRICES = "prices"
        private const val VOICE_PRICE = "voice_per_1m"
        private const val FREE_MODE = "free_mode"
        private const val BUDGET_ON = "budget_on"
        private const val BUDGET_USD = "budget_usd"
        private const val NOTICE_MONTH = "budget_notice_month"
        private const val NOTICE_AT = "budget_notice_at"
        const val NOTICE_WINDOW_MS = 60_000L

        /**
         * The app's meter, installed by [AiSettings.get]. [LlmClient.create] meters and gates through it; null (plain
         * JVM tests) means no metering and no gating.
         */
        @Volatile var current: UsageMeter? = null

        fun get(context: Context): UsageMeter = current ?: synchronized(this) {
            current ?: UsageMeter(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)).also { current = it }
        }

        fun money(usd: Double): String = when {
            usd == 0.0 -> "$0"
            usd < 0.01 -> "<$0.01"
            else -> String.format(Locale.US, "$%.2f", usd)
        }

        fun count(n: Long): String = when {
            n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
            n >= 10_000 -> "${n / 1000}k"
            n >= 1_000 -> String.format(Locale.US, "%.1fk", n / 1000.0)
            else -> n.toString()
        }
    }
}

/**
 * Meters (and gates) every call of [inner]: refuses while free mode is in force (checked per call, so a cached client
 * stops too), and records each finished call with the usage the provider reported.
 */
class MeteredClient(
    private val inner: LlmClient,
    private val provider: ProviderKind,
    val feature: UsageFeature,
    private val meter: UsageMeter,
) : LlmClient {
    override val model get() = inner.model

    override suspend fun chat(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit): LlmResult =
        metered { inner.chat(system, messages, tools, onText) }

    override suspend fun chatStreaming(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onToolCall: (ToolCall) -> Unit): LlmResult =
        metered { inner.chatStreaming(system, messages, tools, onToolCall) }

    override fun warmUp() {
        if (meter.refusal(provider, feature) == null) inner.warmUp()
    }

    private inline fun metered(call: () -> LlmResult): LlmResult {
        meter.refusal(provider, feature)?.let { throw it }
        // A failed or cancelled call isn't counted: its usage never arrived.
        return call().also { meter.record(feature, provider, model, it.usage) }
    }
}
