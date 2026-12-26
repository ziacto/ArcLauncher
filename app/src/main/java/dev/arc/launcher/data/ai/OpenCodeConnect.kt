package dev.arc.launcher.data.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * One-tap "Connect OpenCode": open OpenCode's console in the browser, come back, tap "Use the key I copied", and ARC
 * stores the key (encrypted), selects the cheapest fitting models and checks what the key unlocks.
 *
 * OpenCode documents no OAuth / "Sign in with OpenCode" for third-party apps (only the opencode TUI's own sign-in),
 * so the key is copied by the user. The clipboard is read ONLY inside [useCopiedKey], which runs on the user's tap,
 * never on resume or in the background, and the key is never shown or logged.
 */
object OpenCodeConnect {
    /** Where keys are created and copied (OpenCode's docs point to the Console; key and billing pages live there). */
    const val CONSOLE_URL = "https://opencode.ai/console"
    /** Zen credits are added under Billing in the same Console. */
    const val TOP_UP_URL = "https://opencode.ai/console"

    const val GO_BASE = "https://opencode.ai/inference/go/openai/v1"
    const val ZEN_BASE = "https://opencode.ai/inference/openai/v1"
    /** Cheapest fast chat model on Go, and Go's image-capable model. */
    const val CHAT_MODEL = "deepseek-v4.1-flash-fast"
    const val VISION_MODEL = "qwen3.8-flash"
    const val VOICE_MODEL = "kokoro-82m"

    /** An 8×8 white PNG (the smallest useful image for a vision check). */
    const val TINY_PNG_BASE64 =
        "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAICAIAAABLbSncAAAAD0lEQVR42mP4jwMwDC0JALoev0GJ6La7AAAAAElFTkSuQmCC"

    /** Loose shape check: OpenCode keys look like "oc_sk_…"; "sk-…" style keys are accepted too. */
    private val KEY = Regex("^(oc_[A-Za-z0-9]|sk[-_])[A-Za-z0-9_\\-.]{14,200}$")

    sealed interface KeyCheck {
        data class Ok(val key: String) : KeyCheck
        data object Empty : KeyCheck
        data object NotAKey : KeyCheck
    }

    /** Validates copied text without ever echoing it. */
    fun checkKey(raw: String?): KeyCheck {
        val s = raw?.trim().orEmpty().removePrefix("Bearer ").trim()
        if (s.isEmpty()) return KeyCheck.Empty
        return if (KEY.matches(s)) KeyCheck.Ok(s) else KeyCheck.NotAKey
    }
}

/** One line of the connection checklist. */
sealed interface Check {
    data object Ok : Check
    /** The key works but Zen has no balance (HTTP 402): the premium voice needs a top-up. */
    data object NeedsBalance : Check
    data class Failed(val reason: String) : Check
    data class Skipped(val reason: String) : Check
}

data class Checklist(val ai: Check, val vision: Check, val voice: Check)

sealed interface ConnectState {
    data object Idle : ConnectState
    /** The browser was opened; when the user comes back we ask before touching the clipboard. */
    data object InBrowser : ConnectState
    /** Back from the browser: "Use the OpenCode key you copied?" */
    data object AskToUse : ConnectState
    data class Invalid(val message: String) : ConnectState
    data object Testing : ConnectState
    data class Done(val checklist: Checklist) : ConnectState
}

/**
 * The connect flow as a state machine, free of Android so it tests on the JVM. [clipboard] reads the clipboard and is
 * called only from [useCopiedKey] (a user tap). [save] stores the key and selects OpenCode Go; [test] runs the checks.
 */
class ConnectFlow(
    private val clipboard: () -> String?,
    private val save: (String) -> Unit,
    private val test: suspend (String) -> Checklist,
) {
    private val _state = MutableStateFlow<ConnectState>(ConnectState.Idle)
    val state: StateFlow<ConnectState> = _state

    /** "Connect OpenCode" tapped: the caller opens the returned URL. */
    fun start(): String {
        _state.value = ConnectState.InBrowser
        return OpenCodeConnect.CONSOLE_URL
    }

    /** The app came back to the front. Never reads the clipboard: only asks. */
    fun onResumed() {
        if (_state.value == ConnectState.InBrowser) _state.value = ConnectState.AskToUse
    }

    /** The user tapped "Use the key I copied": the one place the clipboard is read. */
    suspend fun useCopiedKey() {
        if (_state.value == ConnectState.Testing) return
        when (val k = OpenCodeConnect.checkKey(clipboard())) {
            OpenCodeConnect.KeyCheck.Empty ->
                _state.value = ConnectState.Invalid("Nothing copied yet. Copy your key in the OpenCode console, then tap again.")
            OpenCodeConnect.KeyCheck.NotAKey ->
                _state.value = ConnectState.Invalid("That doesn't look like an OpenCode key (they start with oc_sk_). Copy the key itself, then tap again.")
            is OpenCodeConnect.KeyCheck.Ok -> {
                save(k.key)
                _state.value = ConnectState.Testing
                try {
                    _state.value = ConnectState.Done(test(k.key))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    _state.value = ConnectState.Idle // the screen closed mid-check: the key is saved, start over cleanly
                    throw e
                }
            }
        }
    }

    fun dismiss() { _state.value = ConnectState.Idle }
}

/**
 * The checks run after connecting, each as small as it can be: a 1-token chat on Go with [OpenCodeConnect.CHAT_MODEL],
 * a 1-token look at an 8×8 image with [OpenCodeConnect.VISION_MODEL] (Go's allowance, so effectively free), and a
 * two-character Kokoro request on Zen, which tells "works" from "no balance" (HTTP 402).
 */
class OpenCodeProbe(private val transport: HttpTransport = UrlConnectionTransport, private val meter: UsageMeter? = UsageMeter.current) {

    suspend fun run(key: String): Checklist = withContext(Dispatchers.IO) {
        val ai = chat(key, null)
        val vision = if (ai == Check.Ok) chat(key, OpenCodeConnect.TINY_PNG_BASE64) else Check.Skipped("needs the AI check first")
        Checklist(ai, vision, voice(key))
    }

    private fun chat(key: String, image: String?): Check {
        val model = if (image == null) OpenCodeConnect.CHAT_MODEL else OpenCodeConnect.VISION_MODEL
        val content: Any = if (image == null) "Hi" else JSONArray()
            .put(JSONObject().put("type", "text").put("text", "Colour?"))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/png;base64,$image")))
        val body = JSONObject().put("model", model).put("max_tokens", 1).put("stream", false)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val headers = mapOf("authorization" to "Bearer $key", "x-opencode-session" to java.util.UUID.randomUUID().toString())
        val res = try {
            transport.post("${OpenCodeConnect.GO_BASE}/chat/completions", headers, body.toString(), null)
        } catch (e: AiError) {
            return Check.Failed(e.message.orEmpty())
        }
        if (res.code in 200..299) {
            val usage = runCatching { Usage.fromOpenAi(JSONObject(res.body).optJSONObject("usage")) }.getOrNull()
            meter?.record(UsageFeature.SETUP, ProviderKind.OPENCODE_GO, model, usage)
            return Check.Ok
        }
        return Check.Failed(
            when (res.code) {
                401 -> "Key not accepted. Copy it again from the OpenCode console."
                403 -> "This key has no OpenCode Go subscription."
                404 -> "Model $model isn't available on your plan."
                429 -> "Go's usage limit is reached for now. Try again later."
                in 300..399 -> "OpenCode redirected the request; try again later."
                else -> "OpenCode answered with an error (${res.code})."
            }
        )
    }

    private fun voice(key: String): Check {
        val input = "Hi"
        val body = JSONObject().put("model", OpenCodeConnect.VOICE_MODEL).put("voice", "am_michael").put("input", input)
            .put("response_format", "pcm")
        val res = try {
            transport.post("${OpenCodeConnect.ZEN_BASE}/audio/speech", mapOf("authorization" to "Bearer $key"), body.toString(), null)
        } catch (e: AiError) {
            return Check.Failed(e.message.orEmpty())
        }
        return when {
            res.code in 200..299 -> Check.Ok.also { meter?.recordVoice(OpenCodeConnect.VOICE_MODEL, input.length, UsageFeature.SETUP) }
            res.code == 402 -> Check.NeedsBalance
            res.code == 401 || res.code == 403 -> Check.Failed("Key not accepted for the premium voice.")
            else -> Check.Failed("Voice check failed (${res.code}).")
        }
    }
}
