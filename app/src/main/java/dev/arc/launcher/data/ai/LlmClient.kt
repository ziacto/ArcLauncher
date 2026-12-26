package dev.arc.launcher.data.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder

// ---- Provider-neutral conversation model ---------------------------------------------------------

data class ToolSpec(
    val name: String,
    val description: String,
    /** JSON Schema object with `required` and `additionalProperties: false`. */
    val schema: JSONObject,
    /** Outward-facing actions (messaging, etc.) need an explicit tap before they run. */
    val requiresConfirm: Boolean = false,
)

data class ToolCall(val id: String, val name: String, val args: JSONObject)

data class ToolResult(val callId: String, val name: String, val content: String, val isError: Boolean = false)

/** An image sent with a user turn (the agent's screenshot fallback). [base64] has no data: prefix. */
data class ImagePart(val mime: String, val base64: String)

sealed interface ChatMsg {
    data class User(val text: String, val images: List<ImagePart> = emptyList()) : ChatMsg

    /**
     * An assistant turn. [native] is the provider's own content (Anthropic content blocks, including
     * thinking blocks, which must be replayed unchanged on the next request); other providers rebuild
     * the turn from [text] and [toolCalls].
     */
    data class Assistant(val text: String, val toolCalls: List<ToolCall> = emptyList(), val native: JSONArray? = null) : ChatMsg

    data class ToolResults(val results: List<ToolResult>) : ChatMsg
}

data class LlmResult(
    val text: String,
    val toolCalls: List<ToolCall>,
    val stopReason: String,
    val native: JSONArray? = null,
    /** Tokens the provider reported for this call (null when it reported none). Counted by [UsageMeter]. */
    val usage: Usage? = null,
) {
    fun asMessage() = ChatMsg.Assistant(text, toolCalls, native)
}

data class TestResult(val latencyMs: Long, val model: String, val reply: String)

/** Typed failures with messages written for people, not developers. */
sealed class AiError(message: String) : Exception(message) {
    class InvalidKey : AiError("The provider rejected the API key. Check it in AI settings.")
    class MalformedKey : AiError("The API key contains a line break or characters a key can't have. Paste it again in AI settings.")
    class ModelNotFound(model: String) : AiError("Model \"$model\" wasn't found. Pick another model in AI settings.")
    class Unreachable(detail: String) : AiError("Couldn't reach the AI ($detail). Check the connection or address.")
    class RateLimited : AiError("The provider is rate-limiting requests. Try again in a moment.")
    class NotConfigured : AiError("No AI is set up yet. Open AI settings to connect one.")
    class Insecure : AiError("Plain http:// is only allowed for a model on your own network, without a key.")
    class Other(code: Int, detail: String) : AiError("The AI returned an error ($code): ${detail.take(160)}")
    class FreeMode : AiError("Free mode is on — $MUSE_NAME can still do instant commands. Turn it off in AI & $MUSE_NAME settings.")
    class BudgetReached(cap: String) : AiError(
        "This month's AI budget ($cap) is used up, so $MUSE_NAME switched to free mode. Instant commands and the phone voice " +
            "still work. Raise the cap in AI & $MUSE_NAME settings."
    )
}

interface LlmClient {
    val model: String

    suspend fun chat(
        system: String,
        messages: List<ChatMsg>,
        tools: List<ToolSpec> = emptyList(),
        onText: (String) -> Unit = {},
    ): LlmResult

    /**
     * Like [chat], but hands each tool call to [onToolCall] as soon as it has finished streaming, so the
     * caller can act on it while the model is still writing the next one. [onToolCall] runs on the I/O
     * thread. The default waits for the whole reply; streaming providers override it.
     */
    suspend fun chatStreaming(
        system: String,
        messages: List<ChatMsg>,
        tools: List<ToolSpec>,
        onToolCall: (ToolCall) -> Unit,
    ): LlmResult = chat(system, messages, tools).also { it.toolCalls.forEach(onToolCall) }

    /**
     * Opens the connection to the provider ahead of a request (DNS, TCP and TLS, ~200-600 ms on mobile) so the
     * real request reuses it from the keep-alive pool. Blocking: call it off the main thread. Best effort.
     */
    fun warmUp() {}

    suspend fun testConnection(): TestResult {
        val t0 = System.currentTimeMillis()
        val r = chat("Reply with the single word OK.", listOf(ChatMsg.User("ping")))
        return TestResult(System.currentTimeMillis() - t0, model, r.text.trim().take(40))
    }

    companion object {
        /**
         * The client for [config]. While a [UsageMeter] is installed (the app always has one), every call is metered for
         * [feature] (guessed from the caller when null) and refused with a friendly [AiError] while free mode is on.
         */
        fun create(
            config: AiConfig,
            key: String?,
            transport: HttpTransport = UrlConnectionTransport,
            feature: UsageFeature? = null,
        ): LlmClient {
            if (config.provider == ProviderKind.NONE) throw AiError.NotConfigured()
            val meter = UsageMeter.current ?: return createRaw(config, key, transport)
            val f = feature ?: UsageFeature.infer()
            meter.refusal(config.provider, f)?.let { throw it }
            return MeteredClient(createRaw(config, key, transport), config.provider, f, meter)
        }

        private fun createRaw(config: AiConfig, key: String?, transport: HttpTransport): LlmClient {
            val base = config.effectiveBaseUrl
            val model = config.effectiveModel
            if (config.provider == ProviderKind.NONE) throw AiError.NotConfigured()
            if (config.provider.needsKey && config.provider != ProviderKind.OPENAI_COMPATIBLE && key.isNullOrBlank()) {
                throw AiError.InvalidKey()
            }
            requireSafeUrl(base, hasKey = !key.isNullOrBlank())
            return when (config.provider) {
                ProviderKind.CLAUDE -> AnthropicClient(base, key.orEmpty(), model, transport)
                ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE, ProviderKind.OPENCODE_ZEN -> OpenAiClient(base, key, model, transport)
                ProviderKind.OPENCODE_GO -> OpenAiClient(
                    base, key, model, transport, config.provider.fallbackBaseUrls,
                    // Go routes and caches per conversation; one stable id per client (= per Muse session).
                    extraHeaders = mapOf("x-opencode-session" to java.util.UUID.randomUUID().toString()),
                )
                ProviderKind.GEMINI -> GeminiClient(base, key.orEmpty(), model, transport)
                ProviderKind.OLLAMA_LAN -> OllamaClient(base, model, transport)
                ProviderKind.NONE -> throw AiError.NotConfigured()
            }
        }

        /** Keys only ever travel over https; http is limited to keyless models on the local network. */
        internal fun requireSafeUrl(base: String, hasKey: Boolean) {
            val url = runCatching { URL(base) }.getOrNull() ?: throw AiError.Unreachable("invalid address")
            if (url.protocol == "https") return
            if (url.protocol != "http" || hasKey || !isLocalHost(url.host)) throw AiError.Insecure()
        }

        private fun isLocalHost(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".local")) return true
            val ip = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
            return ip.isSiteLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress
        }
    }
}

// ---- Transport -------------------------------------------------------------------------------------

data class HttpResponse(val code: Int, val body: String)

/** Seam for tests. [onLine] receives each line of a streamed (SSE/NDJSON) 2xx body. */
fun interface HttpTransport {
    fun post(url: String, headers: Map<String, String>, body: String, onLine: ((String) -> Unit)?): HttpResponse

    /** A cheap request to [url]'s host so the next [post] finds a ready connection. Best effort, blocking. */
    fun warm(url: String) {}
}

/**
 * HttpURLConnection keeps finished connections in a keep-alive pool per host, but only when the response body was read
 * to the end and closed and [HttpURLConnection.disconnect] was NOT called (on Android, disconnect closes the socket).
 * So success paths read fully and leave the connection to the pool; only failures and cancellations disconnect.
 */
object UrlConnectionTransport : HttpTransport {
    override fun warm(url: String) {
        val conn = runCatching { URL(url).openConnection() as HttpURLConnection }.getOrNull() ?: return
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "HEAD"
            conn.connectTimeout = 4_000
            conn.readTimeout = 4_000
            conn.responseCode // any status will do: the handshake is what we came for
            (if (conn.responseCode < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes() }
        } catch (e: IOException) {
            conn.disconnect()
        }
    }

    override fun post(url: String, headers: Map<String, String>, body: String, onLine: ((String) -> Unit)?): HttpResponse {
        // A pasted key with a trailing newline or a non-ASCII look-alike character makes HttpURLConnection throw
        // (or splits the header): refuse it with a message that says what to fix, before anything is sent.
        headers.forEach { (k, v) -> if (!headerSafe(v)) throw if (isAuthHeader(k)) AiError.MalformedKey() else AiError.Unreachable("bad $k header") }
        val conn = try {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                // Never follow redirects: HttpURLConnection would replay the auth headers (x-api-key,
                // x-goog-api-key, Authorization, x-opencode-session) to whatever host the Location names.
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 60_000
                doOutput = true
                setRequestProperty("content-type", "application/json")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
        } catch (e: IOException) {
            throw AiError.Unreachable(e.javaClass.simpleName)
        } catch (e: IllegalArgumentException) {
            throw AiError.Unreachable(e.javaClass.simpleName)
        }
        var reusable = false
        try {
            val code = conn.responseCode
            if (code in 300..399) throw AiError.Unreachable(REDIRECT_DETAIL)
            if (code in 200..299 && onLine != null) {
                conn.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        try {
                            onLine(line)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: AiError) {
                            throw e
                        } catch (e: RuntimeException) {
                            // A malformed event (JSONException, a bad index, a null) from the stream parser: the
                            // provider's answer, not a crash for the user.
                            throw AiError.Other(code, "unreadable stream: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
                        }
                    }
                }
                reusable = true
                return HttpResponse(code, "")
            }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return HttpResponse(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty()).also { reusable = true }
        } catch (e: IOException) {
            throw AiError.Unreachable(e.javaClass.simpleName)
        } finally {
            // A half-read stream (error, or a cancelled request aborting from onLine) can't be reused: close it.
            if (!reusable) conn.disconnect()
        }
    }

    /** One line of printable ASCII (what an HTTP header value, and so an API key, may be). */
    internal fun headerSafe(v: String): Boolean = v.all { it in ' '..'~' }

    private fun isAuthHeader(name: String): Boolean {
        val n = name.lowercase()
        return n == "authorization" || n.endsWith("api-key") || n == "x-goog-api-key"
    }
}

/** Why a request that got a 3xx answer failed. A redirect is never followed (see [UrlConnectionTransport]). */
internal const val REDIRECT_DETAIL = "the address redirects elsewhere; enter the final https address"

internal fun mapHttpError(code: Int, body: String, model: String): AiError = when (code) {
    in 300..399 -> AiError.Unreachable(REDIRECT_DETAIL)
    401, 403 -> AiError.InvalidKey()
    404 -> AiError.ModelNotFound(model)
    429, 529 -> AiError.RateLimited()
    else -> AiError.Other(code, runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull() ?: body)
}

private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

/**
 * [onLine] that stops a streamed read once the calling coroutine is cancelled. Blocking socket reads ignore coroutine
 * cancellation, so without this a cancelled request (a replaced question, a discarded speculative start) would keep
 * streaming its text into callbacks; throwing here ends the read and drops that connection.
 */
private suspend fun abortable(onLine: (String) -> Unit): (String) -> Unit {
    val job = currentCoroutineContext()[Job]
    return { line -> if (job?.isActive == false) throw CancellationException("request cancelled"); onLine(line) }
}

/** Parses tool input JSON defensively: a truncated or invalid object becomes an error marker. */
internal fun parseArgs(raw: String): JSONObject =
    runCatching { if (raw.isBlank()) JSONObject() else JSONObject(raw) }
        .getOrElse { JSONObject().put("__invalid_json__", raw.take(200)) }

// ---- Anthropic (Claude) Messages API -----------------------------------------------------------

class AnthropicClient(
    private val base: String,
    private val key: String,
    override val model: String,
    private val transport: HttpTransport,
) : LlmClient {

    internal fun requestBody(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>): JSONObject {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 2048)
            .put("stream", true)
            .put("system", system)
            .put("messages", JSONArray().apply { messages.forEach { put(toNative(it)) } })
            // Voice answers should be fast: low effort keeps thinking short on every current model.
            .put("output_config", JSONObject().put("effort", "low"))
        if (tools.isNotEmpty()) {
            body.put("tools", JSONArray().apply {
                tools.forEach {
                    put(
                        JSONObject().put("name", it.name).put("description", it.description)
                            .put("input_schema", it.schema).put("strict", true).put("eager_input_streaming", true)
                    )
                }
            })
        }
        // Sonnet/Opus: route policy declines to a fallback model server-side instead of failing.
        if (usesFallbacks()) body.put("fallbacks", "default")
        return body
    }

    private fun usesFallbacks() = model.startsWith("claude-sonnet-5-5") || model.startsWith("claude-opus-5-5")

    private fun toNative(m: ChatMsg): JSONObject = when (m) {
        is ChatMsg.User -> JSONObject().put("role", "user").put(
            "content",
            if (m.images.isEmpty()) m.text else JSONArray().apply {
                m.images.forEach {
                    put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", it.mime).put("data", it.base64)))
                }
                put(JSONObject().put("type", "text").put("text", m.text))
            },
        )
        is ChatMsg.Assistant -> JSONObject().put("role", "assistant").put(
            "content",
            m.native ?: JSONArray().apply {
                if (m.text.isNotEmpty()) put(JSONObject().put("type", "text").put("text", m.text))
                m.toolCalls.forEach { put(JSONObject().put("type", "tool_use").put("id", it.id).put("name", it.name).put("input", it.args)) }
            },
        )
        // All results of one turn go back in a single user message.
        is ChatMsg.ToolResults -> JSONObject().put("role", "user").put("content", JSONArray().apply {
            m.results.forEach {
                put(JSONObject().put("type", "tool_result").put("tool_use_id", it.callId).put("content", it.content).put("is_error", it.isError))
            }
        })
    }

    override suspend fun chat(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit): LlmResult =
        send(system, messages, tools, onText) {}

    override suspend fun chatStreaming(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onToolCall: (ToolCall) -> Unit): LlmResult =
        send(system, messages, tools, {}, onToolCall)

    override fun warmUp() = transport.warm("$base/v1/messages")

    private suspend fun send(
        system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit, onToolCall: (ToolCall) -> Unit,
    ): LlmResult {
        val stream = AnthropicStream(onText, onToolCall)
        val onLine = abortable(stream::onLine)
        return io { sendBlocking(system, messages, tools, stream, onLine) }
    }

    private fun sendBlocking(
        system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, stream: AnthropicStream, onLine: (String) -> Unit,
    ): LlmResult {
        val headers = buildMap {
            put("x-api-key", key)
            put("anthropic-version", "2023-06-01")
            if (usesFallbacks()) put("anthropic-beta", "server-side-fallback-2026-07-01")
        }
        val res = transport.post("$base/v1/messages", headers, requestBody(system, messages, tools).toString(), onLine)
        if (res.code !in 200..299) throw mapHttpError(res.code, res.body, model)
        return stream.result()
    }
}

/** Rebuilds content blocks from SSE events so they can be replayed verbatim (thinking signatures included). */
internal class AnthropicStream(private val onText: (String) -> Unit, private val onToolCall: (ToolCall) -> Unit = {}) {
    private val blocks = sortedMapOf<Int, JSONObject>()
    private val partialJson = mutableMapOf<Int, StringBuilder>()
    private var stopReason = "end_turn"
    private var error: String? = null
    private var usage: Usage? = null

    fun onLine(line: String) {
        if (!line.startsWith("data:")) return
        val ev = runCatching { JSONObject(line.removePrefix("data:").trim()) }.getOrNull() ?: return
        when (ev.optString("type")) {
            "content_block_start" -> {
                val i = ev.getInt("index")
                blocks[i] = JSONObject(ev.getJSONObject("content_block").toString())
            }
            "content_block_delta" -> {
                val i = ev.getInt("index")
                val b = blocks[i] ?: return
                val d = ev.getJSONObject("delta")
                when (d.optString("type")) {
                    "text_delta" -> d.optString("text").let { b.put("text", b.optString("text") + it); onText(it) }
                    "input_json_delta" -> partialJson.getOrPut(i) { StringBuilder() }.append(d.optString("partial_json"))
                    "thinking_delta" -> b.put("thinking", b.optString("thinking") + d.optString("thinking"))
                    "signature_delta" -> b.put("signature", d.optString("signature"))
                }
            }
            "content_block_stop" -> {
                val i = ev.getInt("index")
                partialJson.remove(i)?.let { blocks[i]?.put("input", parseArgs(it.toString())) }
                blocks[i]?.takeIf { it.optString("type") == "tool_use" }?.let {
                    onToolCall(ToolCall(it.getString("id"), it.getString("name"), it.optJSONObject("input") ?: JSONObject()))
                }
            }
            "message_start" -> Usage.fromAnthropic(ev.optJSONObject("message")?.optJSONObject("usage"))?.let { usage = it }
            "message_delta" -> {
                ev.optJSONObject("delta")?.optString("stop_reason")?.takeIf { it.isNotEmpty() }?.let { stopReason = it }
                // message_delta carries the final output count (and, on some servers, the input counts again).
                ev.optJSONObject("usage")?.let { u ->
                    val prev = usage ?: Usage()
                    val d = Usage.fromAnthropic(u) ?: return@let
                    usage = Usage(
                        if (u.has("input_tokens")) d.inputTokens else prev.inputTokens,
                        d.outputTokens,
                        if (u.has("cache_read_input_tokens")) d.cachedTokens else prev.cachedTokens,
                    )
                }
            }
            "error" -> error = ev.optJSONObject("error")?.optString("message") ?: "stream error"
        }
    }

    fun result(): LlmResult {
        error?.let { throw AiError.Other(500, it) }
        val native = JSONArray().apply { blocks.values.forEach { put(it) } }
        val text = blocks.values.filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
        val calls = blocks.values.filter { it.optString("type") == "tool_use" }
            .map { ToolCall(it.getString("id"), it.getString("name"), it.optJSONObject("input") ?: JSONObject()) }
        // A declined request (HTTP 200, stop_reason "refusal") carries no usable content.
        if (stopReason == "refusal") return LlmResult("I can't help with that one.", emptyList(), stopReason, null, usage)
        return LlmResult(text, calls, stopReason, native, usage)
    }
}

// ---- OpenAI Chat Completions (and compatible servers) ------------------------------------------

class OpenAiClient(
    private val base: String,
    private val key: String?,
    override val model: String,
    private val transport: HttpTransport,
    /** Tried in order after [base] when it answers 404; the first base that works is remembered. */
    private val fallbackBases: List<String> = emptyList(),
    /** Provider-specific headers sent with every request (e.g. OpenCode Go's session id). */
    private val extraHeaders: Map<String, String> = emptyMap(),
    /** Ask for token counts in the stream (`stream_options.include_usage`); dropped for servers that reject it. */
    private val includeUsage: Boolean = true,
) : LlmClient {

    private fun endpointFor(b: String) = if (b.endsWith("/v1")) "$b/chat/completions" else "$b/v1/chat/completions"

    internal fun requestBody(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>): JSONObject {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        messages.forEach { m ->
            when (m) {
                is ChatMsg.User -> msgs.put(JSONObject().put("role", "user").put(
                    "content",
                    if (m.images.isEmpty()) m.text else JSONArray().apply {
                        put(JSONObject().put("type", "text").put("text", m.text))
                        m.images.forEach {
                            put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:${it.mime};base64,${it.base64}")))
                        }
                    },
                ))
                is ChatMsg.Assistant -> msgs.put(JSONObject().put("role", "assistant").put("content", m.text).apply {
                    if (m.toolCalls.isNotEmpty()) put("tool_calls", JSONArray().apply {
                        m.toolCalls.forEach {
                            put(JSONObject().put("id", it.id).put("type", "function")
                                .put("function", JSONObject().put("name", it.name).put("arguments", it.args.toString())))
                        }
                    })
                })
                is ChatMsg.ToolResults -> m.results.forEach {
                    msgs.put(JSONObject().put("role", "tool").put("tool_call_id", it.callId).put("content", it.content))
                }
            }
        }
        return JSONObject().put("model", model).put("stream", true).put("messages", msgs).apply {
            if (tools.isNotEmpty()) put("tools", openAiTools(tools))
            if (includeUsage && base !in noUsageOption) put("stream_options", JSONObject().put("include_usage", true))
        }
    }

    override suspend fun chat(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit): LlmResult =
        send(system, messages, tools, onText) {}

    override suspend fun chatStreaming(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onToolCall: (ToolCall) -> Unit): LlmResult =
        send(system, messages, tools, {}, onToolCall)

    override fun warmUp() = transport.warm(endpointFor(workingBase[base] ?: base))

    private suspend fun send(
        system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit, onToolCall: (ToolCall) -> Unit,
    ): LlmResult {
        val abort = abortable {}
        return io { sendBlocking(system, messages, tools, onText, onToolCall, abort) }
    }

    private fun sendBlocking(
        system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit, onToolCall: (ToolCall) -> Unit,
        abort: (String) -> Unit,
    ): LlmResult {
        val text = StringBuilder()
        val calls = sortedMapOf<Int, Triple<String, String, StringBuilder>>()
        // Calls stream one after another by index: once a later index starts, every earlier one is complete.
        var handedOver = 0
        fun handOverBefore(index: Int) {
            calls.filterKeys { it in handedOver until index }.values.forEach { onToolCall(ToolCall(it.first, it.second, parseArgs(it.third.toString()))) }
            handedOver = maxOf(handedOver, index)
        }
        var finish = "stop"
        var usage: Usage? = null
        val headers = extraHeaders + (if (key.isNullOrBlank()) emptyMap() else mapOf("authorization" to "Bearer $key"))
        var body = requestBody(system, messages, tools).toString()
        // Gateways with undocumented paths: send the REAL request to each candidate in turn and move on
        // only when it answers 404/405, so a working primary costs exactly one request. The base that
        // answered is remembered for later calls. [onLine] only ever sees a 2xx body.
        val onLine: (String) -> Unit = handler@{ line ->
            abort(line)
            if (!line.startsWith("data:")) return@handler
            val data = line.removePrefix("data:").trim()
            if (data == "[DONE]") return@handler
            val obj = runCatching { JSONObject(data) }.getOrNull() ?: return@handler
            // With include_usage the last chunk has empty choices and the totals; some servers send usage on every chunk.
            Usage.fromOpenAi(obj.optJSONObject("usage"))?.let { usage = it }
            val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: return@handler
            choice.optString("finish_reason").takeIf { it.isNotEmpty() && it != "null" }?.let { finish = it }
            val delta = choice.optJSONObject("delta") ?: return@handler
            delta.optString("content").takeIf { it.isNotEmpty() && it != "null" }?.let { text.append(it); onText(it) }
            delta.optJSONArray("tool_calls")?.let { arr ->
                for (k in 0 until arr.length()) {
                    val tc = arr.getJSONObject(k)
                    val idx = tc.optInt("index", k)
                    handOverBefore(idx)
                    val fn = tc.optJSONObject("function")
                    val cur = calls[idx] ?: Triple(tc.optString("id"), fn?.optString("name").orEmpty(), StringBuilder())
                    val id = cur.first.ifEmpty { tc.optString("id") }
                    val name = cur.second.ifEmpty { fn?.optString("name").orEmpty() }
                    cur.third.append(fn?.optString("arguments").orEmpty())
                    calls[idx] = Triple(id, name, cur.third)
                }
            }
        }
        val candidates = workingBase[base]?.let { listOf(it) } ?: (listOf(base) + fallbackBases)
        var res = transport.post(endpointFor(candidates.first()), headers, body, onLine)
        // A strict server that doesn't know stream_options: remember that and ask again without it.
        if (res.code == 400 && body.contains("\"stream_options\"") && res.body.contains("stream_options")) {
            noUsageOption += base
            body = requestBody(system, messages, tools).toString()
            res = transport.post(endpointFor(candidates.first()), headers, body, onLine)
        }
        for (next in candidates.drop(1)) {
            if (res.code != 404 && res.code != 405) break
            res = transport.post(endpointFor(next), headers, body, onLine).also {
                if (it.code != 404 && it.code != 405) workingBase[base] = next
            }
        }
        if (fallbackBases.isNotEmpty() && res.code != 404 && res.code != 405) workingBase.putIfAbsent(base, candidates.first())
        if (res.code !in 200..299) throw mapHttpError(res.code, res.body, model)
        handOverBefore((calls.keys.maxOrNull() ?: -1) + 1)
        return LlmResult(text.toString(), calls.values.map { ToolCall(it.first, it.second, parseArgs(it.third.toString())) }, finish, usage = usage)
    }

    private companion object {
        /** Primary base → base that actually answered, for providers with [fallbackBases]. */
        val workingBase = java.util.concurrent.ConcurrentHashMap<String, String>()
        /** Bases that answered 400 to `stream_options`. */
        val noUsageOption: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    }
}

internal fun openAiTools(tools: List<ToolSpec>) = JSONArray().apply {
    tools.forEach {
        put(JSONObject().put("type", "function").put(
            "function", JSONObject().put("name", it.name).put("description", it.description).put("parameters", it.schema),
        ))
    }
}

// ---- Google Gemini --------------------------------------------------------------------------------

class GeminiClient(
    private val base: String,
    private val key: String,
    override val model: String,
    private val transport: HttpTransport,
) : LlmClient {

    internal fun requestBody(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>): JSONObject {
        val contents = JSONArray()
        messages.forEach { m ->
            when (m) {
                is ChatMsg.User -> contents.put(JSONObject().put("role", "user").put("parts", JSONArray().apply {
                    m.images.forEach { put(JSONObject().put("inline_data", JSONObject().put("mime_type", it.mime).put("data", it.base64))) }
                    put(JSONObject().put("text", m.text))
                }))
                is ChatMsg.Assistant -> contents.put(JSONObject().put("role", "model").put("parts", JSONArray().apply {
                    if (m.text.isNotEmpty()) put(JSONObject().put("text", m.text))
                    m.toolCalls.forEach { put(JSONObject().put("functionCall", JSONObject().put("name", it.name).put("args", it.args))) }
                }))
                is ChatMsg.ToolResults -> contents.put(JSONObject().put("role", "user").put("parts", JSONArray().apply {
                    m.results.forEach {
                        put(JSONObject().put("functionResponse", JSONObject().put("name", it.name).put("response", JSONObject().put("content", it.content))))
                    }
                }))
            }
        }
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .apply {
                if (tools.isNotEmpty()) put("tools", JSONArray().put(JSONObject().put("functionDeclarations", JSONArray().apply {
                    tools.forEach { put(JSONObject().put("name", it.name).put("description", it.description).put("parameters", geminiSchema(it.schema))) }
                })))
            }
    }

    override fun warmUp() = transport.warm(base)

    override suspend fun chat(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit): LlmResult {
        val abort = abortable {}
        return io { chatBlocking(system, messages, tools, onText, abort) }
    }

    private fun chatBlocking(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit, abort: (String) -> Unit): LlmResult {
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        var finish = "STOP"
        var usage: Usage? = null
        val url = "$base/v1beta/models/${URLEncoder.encode(model, "UTF-8")}:streamGenerateContent?alt=sse"
        val res = transport.post(url, mapOf("x-goog-api-key" to key), requestBody(system, messages, tools).toString()) { line ->
            abort(line)
            if (!line.startsWith("data:")) return@post
            val obj = runCatching { JSONObject(line.removePrefix("data:").trim()) }.getOrNull() ?: return@post
            Usage.fromGemini(obj.optJSONObject("usageMetadata"))?.let { usage = it } // running totals: keep the last
            val cand = obj.optJSONArray("candidates")?.optJSONObject(0) ?: return@post
            cand.optString("finishReason").takeIf { it.isNotEmpty() }?.let { finish = it }
            val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: return@post
            for (k in 0 until parts.length()) {
                val p = parts.getJSONObject(k)
                p.optString("text").takeIf { it.isNotEmpty() }?.let { text.append(it); onText(it) }
                p.optJSONObject("functionCall")?.let {
                    calls += ToolCall("call_${calls.size}", it.getString("name"), it.optJSONObject("args") ?: JSONObject())
                }
            }
        }
        if (res.code !in 200..299) throw mapHttpError(if (res.code == 400 && res.body.contains("API key")) 401 else res.code, res.body, model)
        return LlmResult(text.toString(), calls, finish, usage = usage)
    }
}

/** Gemini's schema dialect rejects `additionalProperties` and `strict`. */
internal fun geminiSchema(schema: JSONObject): JSONObject {
    val out = JSONObject()
    schema.keys().forEach { k ->
        if (k == "additionalProperties" || k == "strict") return@forEach
        val v = schema.get(k)
        out.put(k, if (v is JSONObject) geminiSchema(v) else v)
    }
    return out
}

// ---- Ollama / LM Studio on the local network -------------------------------------------------------

class OllamaClient(
    private val base: String,
    override val model: String,
    private val transport: HttpTransport,
) : LlmClient {

    internal fun requestBody(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>): JSONObject {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        messages.forEach { m ->
            when (m) {
                is ChatMsg.User -> msgs.put(JSONObject().put("role", "user").put("content", m.text).apply {
                    if (m.images.isNotEmpty()) put("images", JSONArray(m.images.map { it.base64 }))
                })
                is ChatMsg.Assistant -> msgs.put(JSONObject().put("role", "assistant").put("content", m.text).apply {
                    if (m.toolCalls.isNotEmpty()) put("tool_calls", JSONArray().apply {
                        m.toolCalls.forEach { put(JSONObject().put("function", JSONObject().put("name", it.name).put("arguments", it.args))) }
                    })
                })
                is ChatMsg.ToolResults -> m.results.forEach { msgs.put(JSONObject().put("role", "tool").put("content", it.content)) }
            }
        }
        return JSONObject().put("model", model).put("stream", true).put("messages", msgs).apply {
            if (tools.isNotEmpty()) put("tools", openAiTools(tools))
        }
    }

    override suspend fun chat(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit): LlmResult = io {
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        var usage: Usage? = null
        val res = transport.post("$base/api/chat", emptyMap(), requestBody(system, messages, tools).toString()) { line ->
            val obj = runCatching { JSONObject(line) }.getOrNull() ?: return@post
            Usage.fromOllama(obj)?.let { usage = it }
            val msg = obj.optJSONObject("message") ?: return@post
            msg.optString("content").takeIf { it.isNotEmpty() }?.let { text.append(it); onText(it) }
            msg.optJSONArray("tool_calls")?.let { arr ->
                for (k in 0 until arr.length()) {
                    val fn = arr.getJSONObject(k).getJSONObject("function")
                    val args = fn.opt("arguments")
                    calls += ToolCall("call_${calls.size}", fn.getString("name"), args as? JSONObject ?: parseArgs(args?.toString().orEmpty()))
                }
            }
        }
        if (res.code !in 200..299) throw mapHttpError(res.code, res.body, model)
        LlmResult(text.toString(), calls, "stop", usage = usage)
    }
}
