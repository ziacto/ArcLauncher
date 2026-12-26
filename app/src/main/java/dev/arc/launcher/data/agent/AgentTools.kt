package dev.arc.launcher.data.agent

import dev.arc.launcher.data.ai.LauncherTools
import dev.arc.launcher.data.ai.ToolCall
import dev.arc.launcher.data.ai.ToolSpec
import org.json.JSONArray
import org.json.JSONObject

/** The agent's device-control vocabulary, plus a parser from model tool calls to [AgentAction]s. */
object AgentTools {
    private fun str(d: String) = JSONObject().put("type", "string").put("description", d)
    private fun int(d: String) = JSONObject().put("type", "integer").put("description", d)
    private fun enum(d: String, vararg v: String) = JSONObject().put("type", "string").put("description", d).put("enum", JSONArray(v.toList()))
    private val why = "why" to str("Short imperative shown to the user, e.g. \"Tap Send\" or \"Open the chat with Sara\"")

    private val expect = "expect" to str(
        "Optional: short text you expect on screen after this step (e.g. the chat title). It is checked right after the " +
            "step; if it's missing you're told, and the rest of this turn's actions are skipped.",
    )

    /** One parsed tool call: the action and the model's optional `expect` text. */
    data class Step(val action: AgentAction, val expect: String?)

    /** Like LauncherTools.tool, but [optional] properties aren't required. */
    private fun spec(name: String, description: String, required: List<Pair<String, JSONObject>>, optional: List<Pair<String, JSONObject>> = emptyList()): ToolSpec {
        val props = JSONObject()
        (required + optional).forEach { (k, v) -> props.put(k, v) }
        val schema = JSONObject().put("type", "object").put("properties", props)
            .put("required", JSONArray(required.map { it.first })).put("additionalProperties", false)
        return ToolSpec(name, description, schema, false)
    }

    val specs: List<ToolSpec> = listOf(
        spec("tap", "Tap an element by its [id] from the latest screen.", listOf("id" to int("Element id"), why), listOf(expect)),
        spec("long_press", "Long-press an element by id.", listOf("id" to int("Element id"), why), listOf(expect)),
        spec("type", "Replace the text of an editable field by id.", listOf("id" to int("Editable element id"), "text" to str("Text to enter"), why), listOf(expect)),
        spec(
            "scroll", "Scroll a list (by id) or the whole screen (id 0).",
            listOf("id" to int("Scrollable element id, or 0 for the screen"), "direction" to enum("Direction", "up", "down", "left", "right"), why),
            listOf(expect),
        ),
        spec(
            "find", "Scroll a list until an element containing the text is visible (up to 6 scrolls). Use it instead of scrolling by hand.",
            listOf("text" to str("Text to look for, e.g. a contact name"), why),
            listOf("id" to int("Scrollable list id, or 0/omit for the screen"), "direction" to enum("Direction", "down", "up")),
        ),
        LauncherTools.tool(
            "swipe", "Swipe between two screen points (pixels). Prefer tap/scroll by id.",
            "x1" to int("Start x"), "y1" to int("Start y"), "x2" to int("End x"), "y2" to int("End y"), why,
        ),
        spec(
            "draw",
            "Draw on a canvas (drawing/whiteboard/signature apps): a shape, some text in single-stroke letters, or freehand strokes. " +
                "Give the canvas element id, or a rect in pixels. Never used on lock screens, PIN or pattern pads.",
            listOf(why),
            listOf(
                "id" to int("Canvas element id"),
                "x" to int("Rect left (px), if no id"), "y" to int("Rect top (px)"), "w" to int("Rect width (px)"), "h" to int("Rect height (px)"),
                "shape" to enum("A shape", *DrawShape.entries.map { it.name.lowercase() }.toTypedArray()),
                "text" to str("Text to write (A–Z, 0–9, . , ! ? - : ')"),
                "strokes" to JSONObject().put("type", "array").put("description", "Freehand: up to 20 strokes, each a list of [x,y] points in 0..1 of the box")
                    .put("items", JSONObject().put("type", "array").put("items", JSONObject().put("type", "array").put("items", JSONObject().put("type", "number")))),
            ),
        ),
        spec("press", "Press a system button.", listOf("button" to enum("System button", "back", "home", "recents", "notifications"), why), listOf(expect)),
        spec("open_app", "Open an installed app by name (faster than finding its icon).", listOf("name" to str("App name"), why), listOf(expect)),
        LauncherTools.tool("wait", "Wait for the screen to load (max 3000 ms).", "ms" to int("Milliseconds")),
        LauncherTools.tool("look", "Get a screenshot of the screen when the element list isn't enough (images, canvas, games)."),
        spec(
            "plan", "Declare or update a short plan (max 8 steps) for a multi-step goal, and which step you're on. It is shown back to you every turn.",
            listOf("steps" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "Short steps"), "current" to int("Current step, 1-based")),
        ),
        LauncherTools.tool("ask_user", "Ask the user a short question when the goal is ambiguous or you need information.", "question" to str("The question")),
        spec(
            "take_over",
            "Hand the phone to the user for a step only they may do: logging in, a password, a one-time/SMS code, a captcha, " +
                "or a card/payment PIN. You pause until they say continue; then you get the new screen.",
            listOf("reason" to str("What the user must do, e.g. \"enter the verification code\"")),
        ),
        spec(
            "done", "Finish: the goal is complete, or it can't be done. Summarise what happened in one sentence.",
            listOf("summary" to str("One-sentence result")),
            listOf(
                "evidence" to str("Short text visible on the current screen that proves the goal is done (e.g. the saved event's title)"),
                "success" to JSONObject().put("type", "boolean").put("description", "false when the goal can't be done"),
            ),
        ),
    )

    /** [parse] plus the `expect` text, trimmed (null when absent). */
    fun parseStep(call: ToolCall): Step? =
        parse(call)?.let { Step(it, call.args.optString("expect").replace('\n', ' ').trim().take(80).ifBlank { null }) }

    fun parse(call: ToolCall): AgentAction? {
        val a = call.args
        if (a.has("__invalid_json__")) return null
        val w = a.optString("why").ifBlank { call.name.replace('_', ' ') }
        return when (call.name) {
            "tap" -> AgentAction.Tap(a.optInt("id", -1), w)
            "long_press" -> AgentAction.LongPress(a.optInt("id", -1), w)
            "type" -> AgentAction.Type(a.optInt("id", -1), a.optString("text"), w)
            "scroll" -> AgentAction.Scroll(a.optInt("id", 0).takeIf { it > 0 }, a.optString("direction", "down"), w)
            "swipe" -> AgentAction.Swipe(a.optInt("x1"), a.optInt("y1"), a.optInt("x2"), a.optInt("y2"), w)
            "press" -> AgentAction.Global(a.optString("button", "back"), w)
            "open_app" -> AgentAction.OpenApp(a.optString("name"), w)
            "wait" -> AgentAction.Wait(a.optLong("ms", 800).coerceIn(100, 3000))
            "look" -> AgentAction.Look()
            "ask_user" -> AgentAction.AskUser(a.optString("question"))
            "done" -> AgentAction.Done(
                a.optString("summary"), evidence = a.optString("evidence").trim().take(80).ifBlank { null },
                success = a.optBoolean("success", true),
            )
            "take_over" -> AgentAction.TakeOver(SafetyPolicy.takeOverKind(a.optString("reason")))
            "find" -> AgentAction.Find(a.optString("text"), a.optInt("id", 0).takeIf { it > 0 }, a.optString("direction", "down"), w)
            "plan" -> {
                val arr = a.optJSONArray("steps") ?: JSONArray()
                AgentAction.Plan((0 until arr.length()).map { arr.optString(it) }, a.optInt("current", 1))
            }
            "draw" -> {
                val rect = if (a.has("w") && a.has("h")) Box(a.optInt("x"), a.optInt("y"), a.optInt("x") + a.optInt("w"), a.optInt("y") + a.optInt("h")) else null
                val strokes = a.optJSONArray("strokes")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i -> arr.optJSONArray(i) }.map { st ->
                        (0 until st.length()).mapNotNull { j -> st.optJSONArray(j) }.filter { it.length() >= 2 }
                            .map { p -> Pt(p.optDouble(0).toFloat(), p.optDouble(1).toFloat()) }
                    }
                }
                AgentAction.Draw(
                    a.optInt("id", 0).takeIf { it > 0 }, rect,
                    a.optString("shape").ifBlank { null }, a.optString("text").ifBlank { null }, strokes, w,
                )
            }
            else -> null
        }
    }
}
