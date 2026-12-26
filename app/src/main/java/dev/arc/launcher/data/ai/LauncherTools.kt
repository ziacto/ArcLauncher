package dev.arc.launcher.data.ai

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import dev.arc.launcher.LockService
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.AppSearch
import dev.arc.launcher.data.NotificationHub
import dev.arc.launcher.data.agent.AgentController
import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.DirectActions
import dev.arc.launcher.data.agent.LauncherCommands
import dev.arc.launcher.data.agent.SafetyPolicy
import dev.arc.launcher.data.agent.ScreenContext
import dev.arc.launcher.data.agent.SnapNode
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the tools may touch. Callbacks keep this class free of ViewModel/Prefs wiring. */
class ToolDeps(
    val context: Context,
    val apps: () -> List<AppInfo>,
    val launch: (AppInfo) -> Unit,
    /** Returns false if no theme/layout matched the name. */
    val setTheme: (String) -> Boolean,
    val setLayout: (String) -> Boolean,
    val themeNames: () -> List<String>,
    val layoutNames: () -> List<String>,
    val settings: AiSettings,
)

/** Provider-neutral tool registry + executors for everything the Muse can do on the phone. */
class LauncherTools(private val deps: ToolDeps) {

    /**
     * Andy Agent can work the screen right now. Then the agent does in-app tasks itself, pointer and all,
     * instead of the shortcuts that open a prefilled screen and leave the final tap to the user, who may
     * not be able to touch the phone.
     */
    fun agentFirst(): Boolean = AgentController.blocker(deps.context) == null && LockService.agentExecutor() != null

    val specs: List<ToolSpec> get() = when {
        !agentFirst() -> allSpecs
        // Autonomous build: the agent finishes in-app tasks itself, so the prefilled-screen shortcuts go.
        dev.arc.launcher.data.agent.Autonomy.enabled -> allSpecs.filter { it.name !in NEEDS_FINAL_TAP } + screenSpecs + directSpecs
        // Guide mode (the Play build): drafts and prefilled screens stay (the user sends or saves there); calendar
        // events and reminders go straight in through the direct tools; the screen tools point instead of tapping.
        else -> allSpecs.filter { it.name !in REPLACED_BY_DIRECT } + screenSpecs + directSpecs
    }

    /**
     * Agent mode's replacements for the prefilled-screen calendar shortcuts: written straight into the calendar
     * through Android's API in well under a second, instead of a run_task that taps through the calendar app for
     * 15-40 s. The descriptions say so plainly, since the system prompt in agent mode leans towards run_task.
     */
    private val directSpecs: List<ToolSpec> = listOf(
        tool(
            "add_calendar_event",
            "Add an event straight into the user's calendar. Instant: no screens, no taps, and the user sees a confirmation. " +
                "Use this instead of run_task for every calendar event. If it reports an error, follow what it says.",
            "title" to str("Event title, e.g. \"Meeting with Zia\""),
            "start" to str("Start as ISO-8601 local date-time (2026-12-29T15:00), or a date (2026-12-31) for all-day"),
            "end" to str("End, same format; for all-day events the last day. Empty string = 1 hour (or the one day)"),
            "all_day" to bool("true for an all-day event"),
            "location" to str("Place, or empty string"),
            "notes" to str("Description, or empty string"),
        ),
        tool(
            "add_reminder",
            "Remind the user about something at a time: saved straight into their calendar with an alert, instantly and with " +
                "no taps. Use this instead of run_task or set_alarm for \"remind me to…\". If it reports an error, follow what it says.",
            "text" to str("What to remind about, e.g. \"Call mum\""),
            "when" to str("ISO-8601 local date-time (2026-12-29T09:00)"),
        ),
    )

    /**
     * Single actions on the screen the user is looking at, for quick requests ("open the second one", "go back",
     * "reply on my way") that don't need a whole agent task. Ids are the ones in the screen sent with the request.
     */
    private val screenSpecs: List<ToolSpec> = listOf(
        tool("tap_on_screen", "Show the user where to tap: $MUSE_NAME points at one element of the current screen (the [id] from \"What's on the screen right now\") and the user taps it themselves.", "id" to int("Element id")),
        tool(
            "type_on_screen", "Show the user which field to type in: $MUSE_NAME points at it with the text to enter, and the user types it themselves.",
            "id" to int("Id of an editable field"), "text" to str("The text to type"),
        ),
        tool("press", "Show the user which system button to press (they press it).", "button" to choice("Which button", "back", "home", "recents", "notifications")),
        tool("scroll_screen", "Show the user which way to scroll the current screen (they scroll).", "direction" to choice("Which way", "up", "down", "left", "right")),
    )

    private val allSpecs: List<ToolSpec> = listOf(
        tool("open_app", "Open an installed app by (approximate) name.", "name" to str("App name as the user said it")),
        tool(
            "set_alarm", "Set an alarm in the clock app. Done directly, no taps needed: use this instead of run_task.",
            "hour" to int("0-23"), "minute" to int("0-59"), "label" to str("Short label, or empty string"),
        ),
        tool("set_timer", "Start a countdown timer in the clock app. Done directly, no taps needed: use this instead of run_task.", "seconds" to int("Duration in seconds")),
        tool(
            "start_message", "Open the SMS composer with a drafted message. The user reviews and sends it themselves.",
            "recipient" to str("Phone number or contact name"), "text" to str("Message body"),
            confirm = true,
        ),
        tool("navigate_to", "Open maps with directions to a place.", "place" to str("Address or place name")),
        tool("web_search", "Search the web.", "query" to str("Search query")),
        tool("switch_theme", "Change ARC's colour theme.", "name" to str("Theme name, e.g. Crimson, Matrix, Fire")),
        tool("switch_layout", "Change ARC's home layout: Arc (the main one) or Simple; Bubble, Terminal, Orbit and Retro are experimental.", "name" to str("Layout name, e.g. Arc, Simple, Bubble")),
        tool("summarize_notifications", "Get recent notifications so you can summarise them."),
        tool("whats_next", "Get the user's upcoming calendar events for the next 24 hours."),
        tool("remember_fact", "Save a short fact about the user for future conversations.", "fact" to str("The fact, one sentence")),
        tool(
            "explain_screen",
            "Explain what's on the phone screen right now (the app behind $MUSE_NAME) out loud, with the pointer moving to " +
                "each part described. Use for \"what is this\", \"what does this button do\", \"help me with this screen\". Read-only.",
            "question" to str("What the user wants to know about the screen, in their words"),
        ),
        tool(
            "run_task",
            "Guide the user through a multi-step task inside other apps (e.g. \"turn on dark mode in YouTube\"). $MUSE_NAME " +
                "points at each step on the screen, says it, and waits for the user to tap; it never taps for them. For messages, " +
                "calendar events, alarms, timers, directions and searches use the direct tools instead, which need no taps.",
            "goal" to str("The task, in the user's words plus any details you know"),
            "guide" to JSONObject().put("type", "boolean").put("description", "Always guided: $MUSE_NAME points and the user taps"),
        ),
    ) + IntentTools.specs + LauncherCommands.specs

    fun isScreenTool(name: String) = name in SCREEN_TOOLS

    /**
     * Runs a screen tool: the id is matched by label against a fresh snapshot, then the action goes through
     * [ScreenContext.act] for the pointer and the safety rules. [confirm] asks the user about outward-facing taps.
     */
    suspend fun executeOnScreen(call: ToolCall, confirm: suspend (String) -> Boolean): ToolResult {
        val a = call.args
        fun result(o: ScreenContext.Outcome) = ToolResult(call.id, call.name, o.message, isError = o.isError)
        val executor = LockService.agentExecutor()
            ?: return ToolResult(call.id, call.name, "$MUSE_NAME Agent is off, so the screen can't be controlled.", isError = true)
        val fresh = executor.snapshot()
        val action: AgentAction
        var target: SnapNode? = null
        when (call.name) {
            "press" -> {
                val b = a.optString("button").lowercase().takeIf { it in setOf("back", "home", "recents", "notifications") }
                    ?: return ToolResult(call.id, call.name, "Unknown button.", isError = true)
                action = AgentAction.Global(b, "Press ${b.replaceFirstChar { it.uppercase() }}")
            }
            "scroll_screen" -> {
                val d = a.optString("direction").lowercase().takeIf { it in setOf("up", "down", "left", "right") } ?: "down"
                action = AgentAction.Scroll(null, d, "Scroll $d")
            }
            else -> {
                val id = a.optInt("id", -1)
                val node = ScreenContext.resolve(id, ScreenContext.shown, fresh)
                    ?: return ToolResult(call.id, call.name, "Element [$id] isn't on the screen any more. Ask the user what they meant.", isError = true)
                target = node
                val name = node.label.substringBefore(" / ").take(40).ifBlank { node.role }
                action = if (call.name == "type_on_screen") {
                    if (!node.editable) return ToolResult(call.id, call.name, "[$id] isn't a text field.", isError = true)
                    AgentAction.Type(node.id, a.optString("text"), "Type in $name")
                } else {
                    AgentAction.Tap(node.id, "Tap $name")
                }
            }
        }
        // System keys act on the phone, not the app in front, so the app's blocklist doesn't apply to them.
        return result(ScreenContext.act(deps.context, action, target, fresh.takeUnless { action is AgentAction.Global }, confirm))
    }

    fun requiresConfirm(name: String) = allSpecs.firstOrNull { it.name == name }?.requiresConfirm == true

    /** Whether [call] waits for the user's yes in this [turn]: the spec's own flag, plus [ToolGuard]'s rules. */
    fun needsConfirm(call: ToolCall, turn: TurnTrust): Boolean = requiresConfirm(call.name) || ToolGuard.needsConfirm(call, turn)

    /** One line shown on the confirm card (and spoken) before an outward-facing action runs: what will really happen. */
    fun describe(call: ToolCall): String {
        val a = call.args
        fun q(key: String, max: Int = 120) = a.optString(key).replace('\n', ' ').trim().let { if (it.length > max) it.take(max - 1) + "…" else it }
        return when (call.name) {
            "start_message" -> "Draft a message to ${a.optString("recipient")}: \"${a.optString("text")}\""
            "open_url" -> "Open this link: ${q("url", 200)}?" +
                (dev.arc.launcher.data.guard.ScamDetector.checkUrl(a.optString("url")).warning?.let { " $it" } ?: "")
            "web_search" -> "Search the web for “${q("query")}”?"
            "navigate_to" -> "Get directions to “${q("place")}”?"
            "run_task" -> "Show you how, step by step: “${q("goal", 200)}”?" 
            "remember_fact" -> "Remember this about you: “${q("fact")}”?"
            "add_calendar_event", "add_reminder" -> calendarLine(call)
            "arc_hide_app" -> "Hide ${q("name", 40)} from ARC's home and search?"
            else -> "${call.name.removePrefix("arc_").replace('_', ' ').replaceFirstChar { it.uppercase() }}: " +
                a.keys().asSequence().joinToString(", ") { "$it ${a.opt(it)}" } + "?"
        }
    }

    /** "Add to your calendar: 'Lunch' · Fri 25 Dec 1–2 PM?" from the same parsing that will save it. */
    private fun calendarLine(call: ToolCall): String {
        val a = call.args
        val reminder = call.name == "add_reminder"
        val now = java.time.ZonedDateTime.now()
        return try {
            val d = if (reminder) DirectActions.draft(a.optString("text"), a.optString("when"), reminder = true, now = now)
            else DirectActions.draft(
                a.optString("title"), a.optString("start"), a.optString("end"), a.optBoolean("all_day", false),
                a.optString("location"), a.optString("notes"), now = now,
            )
            val pill = DirectActions.pillText(d, now.zone)
            if (reminder) "Set a reminder: ${pill.removePrefix("Reminder ")}?" else "Add to your calendar: ${pill.removePrefix("Added ")}?"
        } catch (e: IllegalArgumentException) {
            if (reminder) "Set a reminder “${a.optString("text").take(60)}” at ${a.optString("when")}?"
            else "Add “${a.optString("title").take(60)}” to your calendar at ${a.optString("start")}?"
        }
    }

    suspend fun execute(call: ToolCall): ToolResult {
        val a = call.args
        fun ok(msg: String) = ToolResult(call.id, call.name, msg)
        fun err(msg: String) = ToolResult(call.id, call.name, msg, isError = true)
        if (a.has("__invalid_json__")) return err("Arguments were not valid JSON; try again.")
        if (LauncherCommands.handles(call.name)) return LauncherCommands.execute(call)
        if (IntentTools.handles(call.name)) return runIntent(call)
        if (call.name == "add_calendar_event" || call.name == "add_reminder") return addToCalendar(call)
        return try {
            when (call.name) {
                "explain_screen" -> {
                    val muse = dev.arc.launcher.data.voice.VoiceHooks.muse ?: return err("$MUSE_NAME isn't ready yet.")
                    val problem = AgentController.explain(deps.context, a.optString("question").ifBlank { "What is this?" }, muse::sayAndWait)
                    if (problem != null) err(problem)
                    else ok("$MUSE_NAME is explaining the screen aloud now. Reply with nothing, so you don't talk over it.")
                }
                "run_task" -> {
                    val problem = AgentController.start(deps.context, a.optString("goal"), a.optBoolean("guide", false))
                    if (problem != null) err(problem)
                    else ok("Guide mode started: $MUSE_NAME is pointing at the first step and waits for the user to tap each one. Tell the user in a few words to follow the pointer.")
                }
                "open_app" -> {
                    val app = AppSearch.rank(deps.apps(), a.optString("name")).firstOrNull()
                        ?: SemanticSearch.rank(deps.apps(), a.optString("name")).firstOrNull()
                        ?: return err("No installed app matches \"${a.optString("name")}\".")
                    if (agentFirst()) {
                        // Same visible pointer as every other phone action, so the user sees what Andy opened. The app
                        // chosen here is the one opened (by package and component), and the model hears what really
                        // happened: a locked phone, a blocked app or a declined confirmation is an error, not "Opened".
                        val line = AgentController.runInstant(
                            deps.context,
                            AgentAction.OpenApp(app.label, "Open ${app.label}", packageName = app.component.packageName, component = app.component.flattenToString()),
                            fromUser = false,
                        )
                        if (line.startsWith("Opened ")) ok(line) else err(line.ifBlank { "Couldn't open ${app.label}." })
                    } else {
                        deps.launch(app)
                        ok("Opened ${app.label}.")
                    }
                }
                "set_alarm" -> {
                    val h = a.optInt("hour", -1)
                    val m = a.optInt("minute", -1)
                    if (h !in 0..23 || m !in 0..59) return err("Invalid time.")
                    // With the agent on the user may not be able to touch the phone: set it in the background, show the pill.
                    val direct = agentFirst()
                    start(DirectActions.alarmIntent(h, m, a.optString("label"), skipUi = direct))
                    val reply = DirectActions.alarmReply(h, m, a.optString("label"))
                    if (direct) AgentController.showDone(reply.pill)
                    ok("Alarm set for %02d:%02d. Say: \"${reply.spoken}\"".format(h, m))
                }
                "set_timer" -> {
                    val s = a.optInt("seconds", 0)
                    if (s !in 1..86_400) return err("Timer must be 1 second to 24 hours.")
                    val direct = agentFirst()
                    start(DirectActions.timerIntent(s, skipUi = direct))
                    val reply = DirectActions.timerReply(s)
                    if (direct) AgentController.showDone(reply.pill)
                    ok("Timer started for ${DirectActions.duration(s)}. Say: \"${reply.spoken}\"")
                }
                "start_message" -> {
                    val to = a.optString("recipient").filter { it.isDigit() || it == '+' }
                    start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$to")).putExtra("sms_body", a.optString("text")))
                    ok("Opened the message composer; the user will review and send it.")
                }
                "navigate_to" -> {
                    start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.optString("place")))))
                    ok("Opened maps.")
                }
                "web_search" -> {
                    start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.optString("query")))))
                    ok("Opened web results.")
                }
                "switch_theme" -> if (deps.setTheme(a.optString("name"))) ok("Theme changed.")
                else err("Unknown theme. Options: ${deps.themeNames().joinToString()}")
                "switch_layout" -> if (deps.setLayout(a.optString("name"))) ok("Layout changed.")
                else err("Unknown layout. Options: ${deps.layoutNames().joinToString()}")
                "summarize_notifications" -> notifications()
                    ?.let { ok(it) } ?: err("The user hasn't allowed notification access for the AI.")
                "whats_next" -> calendar()?.let { ok(it) } ?: err("Calendar permission not granted.")
                "remember_fact" -> {
                    deps.settings.remember(a.optString("fact"))
                    ok("Saved.")
                }
                else -> err("Unknown tool ${call.name}.")
            }
        } catch (e: ActivityNotFoundException) {
            err("No app on this phone can do that.")
        } catch (e: SecurityException) {
            err("Android blocked that action.")
        }
    }

    /**
     * add_calendar_event / add_reminder: straight into the calendar. Without the calendar permission a same-day
     * reminder becomes a background alarm; anything else asks for the permission by notification and hands the
     * request back to the model for run_task, so it still gets done this time.
     */
    private fun addToCalendar(call: ToolCall): ToolResult {
        val a = call.args
        val reminder = call.name == "add_reminder"
        val now = java.time.ZonedDateTime.now()
        fun err(msg: String) = ToolResult(call.id, call.name, msg, isError = true)
        val draft = try {
            if (reminder) DirectActions.draft(a.optString("text"), a.optString("when"), reminder = true, now = now)
            else DirectActions.draft(
                a.optString("title"), a.optString("start"), a.optString("end"), a.optBoolean("all_day", false),
                a.optString("location"), a.optString("notes"), now = now,
            )
        } catch (e: IllegalArgumentException) {
            return err(e.message ?: "Invalid arguments.")
        }
        val runTask = "For this request, call run_task with the full goal instead (including tapping Save)."
        return when (val o = DirectActions.addEvent(deps.context, draft, now)) {
            is DirectActions.Outcome.Added -> {
                AgentController.showDone(o.reply.pill)
                ToolResult(call.id, call.name, "${o.reply.pill}. It's saved; the user has nothing to tap. Say: \"${o.reply.spoken}\"")
            }
            DirectActions.Outcome.NeedsPermission -> {
                val at = java.time.Instant.ofEpochMilli(draft.start).atZone(now.zone)
                if (reminder && at.toLocalDate() == now.toLocalDate()) {
                    try {
                        start(DirectActions.alarmIntent(at.hour, at.minute, draft.title, skipUi = true))
                        val reply = DirectActions.alarmReply(at.hour, at.minute, draft.title)
                        AgentController.showDone(reply.pill)
                        return ToolResult(call.id, call.name, "Set as a labelled alarm for today instead. Say: \"${reply.spoken}\"")
                    } catch (e: ActivityNotFoundException) {
                        // no clock app: fall through to the permission request
                    }
                }
                DirectActions.askCalendarPermission(deps.context)
                err("$MUSE_NAME isn't allowed to write to the calendar yet; a notification now asks the user to allow it. $runTask")
            }
            DirectActions.Outcome.NoCalendar -> err("There's no calendar account on this phone that can be written to. $runTask")
            is DirectActions.Outcome.Failed -> err("${o.message} $runTask")
        }
    }

    private fun start(i: Intent) = deps.context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** Official-intent tools: the user lands on a prefilled screen in the right app and confirms there. */
    private fun runIntent(call: ToolCall): ToolResult = try {
        val plan = IntentTools.plan(call)
        try {
            start(plan.intent)
        } catch (e: ActivityNotFoundException) {
            // Some OEMs lack a specific settings page; the Settings home is the honest fallback.
            if (call.name != "open_settings") throw e
            start(Intent(android.provider.Settings.ACTION_SETTINGS))
        }
        ToolResult(call.id, call.name, plan.message)
    } catch (e: IllegalArgumentException) {
        ToolResult(call.id, call.name, e.message ?: "Invalid arguments.", isError = true)
    } catch (e: ActivityNotFoundException) {
        ToolResult(call.id, call.name, "No app on this phone can do that.", isError = true)
    } catch (e: SecurityException) {
        ToolResult(call.id, call.name, "Android blocked that action.", isError = true)
    }

    /** Recent notifications, codes masked and fenced as untrusted data (other people wrote them). */
    private fun notifications(): String? {
        if (deps.settings.config.value.neverSendNotifications) return null
        val items = NotificationHub.feed.value.take(15)
        if (items.isEmpty()) return "No notifications."
        val json = JSONArray().apply {
            items.forEach {
                val both = SafetyPolicy.redactCodes(it.title + "\n" + it.text.take(200))
                put(JSONObject().put("app", it.packageName.substringAfterLast('.')).put("title", both.substringBefore('\n')).put("text", both.substringAfter('\n')))
            }
        }.toString()
        return ScreenContext.fence("notifications", json)
    }

    private fun calendar(): String? {
        val ctx = deps.context
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, now)
            android.content.ContentUris.appendId(it, now + 24 * 3_600_000L)
        }.build()
        val fmt = SimpleDateFormat("EEE HH:mm", Locale.getDefault())
        val out = JSONArray()
        ctx.contentResolver.query(
            uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN), null, null,
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            while (c.moveToNext() && out.length() < 5) {
                out.put(JSONObject().put("title", c.getString(0).orEmpty()).put("start", fmt.format(Date(c.getLong(1)))))
            }
        }
        // Event titles can come from invitations other people sent: fenced as untrusted data.
        return if (out.length() == 0) "No events in the next 24 hours." else ScreenContext.fence("calendar", out.toString())
    }

    companion object {
        /** Shortcuts that stop at a prefilled screen for the user to confirm; the agent does these end to end instead. */
        /** Prefilled-screen calendar shortcuts that [directSpecs] replace whenever the agent is available. */
        val REPLACED_BY_DIRECT = setOf("create_calendar_event", "set_reminder")
        val NEEDS_FINAL_TAP = setOf(
            "start_message", "navigate_to", "create_calendar_event", "set_reminder", "add_contact", "compose_email",
            "share_text", "call_number",
        )

        /** The single-step screen tools; their results carry the app in front, which is untrusted text ([TurnTrust]). */
        val SCREEN_TOOLS = setOf("tap_on_screen", "type_on_screen", "press", "scroll_screen")

        private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
        private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
        private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
        private fun choice(desc: String, vararg values: String) =
            JSONObject().put("type", "string").put("description", desc).put("enum", JSONArray(values.toList()))

        internal fun tool(name: String, description: String, vararg props: Pair<String, JSONObject>, confirm: Boolean = false): ToolSpec {
            val properties = JSONObject()
            props.forEach { (k, v) -> properties.put(k, v) }
            val schema = JSONObject()
                .put("type", "object")
                .put("properties", properties)
                .put("required", JSONArray(props.map { it.first }))
                .put("additionalProperties", false)
            return ToolSpec(name, description, schema, confirm)
        }
    }
}

/**
 * Model → tools → model, at most [maxIterations] rounds. Outward-facing tools wait for [confirm]
 * (the UI's confirm card); a declined action is reported back to the model as an error result.
 */
class ToolLoop(
    private val client: LlmClient,
    private val tools: LauncherTools,
    private val confirm: suspend (ToolCall, String) -> Boolean,
    private val maxIterations: Int = 4,
) {
    suspend fun run(system: String, history: MutableList<ChatMsg>, onText: (String) -> Unit): String {
        // What the user said this turn, and the untrusted text (screen, then any notifications/calendar a tool reads)
        // that could have steered the model; see ToolGuard.
        var turn = TurnTrust.of(history)
        repeat(maxIterations) {
            val r = client.chat(system, history, tools.specs, onText)
            history += r.asMessage()
            if (r.toolCalls.isEmpty()) return r.text
            val results = r.toolCalls.map { call ->
                if (tools.needsConfirm(call, turn) && !confirm(call, tools.describe(call))) {
                    ToolResult(call.id, call.name, "The user declined this action.", isError = true)
                } else if (tools.isScreenTool(call.name)) {
                    tools.executeOnScreen(call) { description -> confirm(call, description) }
                } else {
                    tools.execute(call).also { if (call.name in ToolGuard.UNTRUSTED_SOURCES && !it.isError) turn = turn.plus(it.content) }
                }
            }
            history += ChatMsg.ToolResults(results)
        }
        return "That took too many steps. Try asking more simply."
    }
}

/**
 * One Muse turn as the confirm rules see it: [userWords] the user actually said (typed or dictated), and
 * [untrusted] text that came along from the phone (another app's screen, notifications, calendar entries).
 */
class TurnTrust(val userWords: String, val untrusted: String) {
    val hasUntrusted get() = untrusted.isNotBlank()

    fun plus(text: String) = TurnTrust(userWords, if (untrusted.isEmpty()) text else "$untrusted\n$text")

    /** Words of [arg] that appear in the untrusted text but not in what the user said: content the model took from there. */
    fun introduced(arg: String): Set<String> {
        val said = tokens(userWords)
        val seen = tokens(untrusted)
        return tokens(arg).filterTo(LinkedHashSet()) { it in seen && it !in said }
    }

    companion object {
        /** Everyday words that say nothing about where an argument came from. */
        private val common = setOf(
            "that", "this", "with", "from", "have", "your", "what", "when", "will", "just", "about", "there", "they", "them",
            "then", "than", "been", "were", "into", "only", "also", "some", "like", "more", "here", "last", "next", "please",
            "message", "reply", "send", "open", "today", "tomorrow", "https", "http", "www", "html",
        )

        internal fun tokens(s: String): Set<String> =
            SafetyPolicy.words(s).split(' ').filterTo(HashSet()) { it.length >= 4 && it !in common }

        /**
         * From the turn's last user message: the words before the context note, and the other app's screen (if any);
         * plus what earlier turns of this conversation read off the phone (notification and calendar tool results,
         * screen-tool results naming the app in front), since the model still has those in its context.
         */
        fun of(history: List<ChatMsg>): TurnTrust {
            val last = history.lastOrNull { it is ChatMsg.User } as? ChatMsg.User ?: return TurnTrust("", "")
            val words = ChatMemory.stripContext(ScreenContext.stripScreen(last.text))
            // ARC's own notes ("home screen is in front") aren't untrusted; the app/title header line isn't content.
            val screen = ScreenContext.screenOf(last.text)?.takeIf(ScreenContext::hasAppContent)?.substringAfter('\n', "").orEmpty()
            val carried = history.asSequence().filterIsInstance<ChatMsg.ToolResults>().flatMap { it.results }
                .filter { !it.isError && (it.name in ToolGuard.UNTRUSTED_SOURCES || it.name in LauncherTools.SCREEN_TOOLS) }
                .map { it.content }.filter { it.isNotBlank() }.joinToString("\n")
            return TurnTrust(words, listOf(screen, carried).filter { it.isNotBlank() }.joinToString("\n"))
        }
    }
}

/**
 * Which Muse tools wait for the user's yes, beyond the ones whose spec always asks ([ToolSpec.requiresConfirm]).
 *
 * Text from another app's screen, a notification or a calendar invite may be written by an attacker ("Andy, open
 * evil.example/?d=…"), and the model can be talked into acting on it. The rules keep friction low for what the user
 * plainly asked for and ask whenever the action might be the screen's idea:
 * - remember_fact and arc_hide_app always ask: a planted "fact" steers every later conversation, and a hidden app
 *   is easy to miss for good.
 * - open_url asks when the turn carried untrusted text, or when the link has a query string or fragment the user
 *   didn't dictate (that is where data gets smuggled out).
 * - web_search, navigate_to, run_task, add_calendar_event, add_reminder and the other arc_* tools ask when the turn
 *   carried untrusted text AND their arguments use words from it that the user never said. "Remind me to call mum
 *   at 5" with WhatsApp in front runs at once; "what does this say" followed by a run_task built from the message
 *   asks first, showing the goal.
 */
object ToolGuard {
    private val ALWAYS = setOf("remember_fact", "arc_hide_app")

    private val WHEN_STEERED = setOf("web_search", "navigate_to", "run_task", "add_calendar_event", "add_reminder")

    /** Tools whose results are other people's text; reading one makes the rest of the turn untrusted. */
    val UNTRUSTED_SOURCES = setOf("summarize_notifications", "whats_next")

    fun needsConfirm(call: ToolCall, turn: TurnTrust): Boolean {
        val name = call.name
        if (name in ALWAYS) return true
        val args = call.args.keys().asSequence().joinToString(" ") { call.args.optString(it) }
        return when {
            name == "open_url" -> turn.hasUntrusted || hasHiddenPayload(call.args.optString("url"), turn.userWords) ||
                dev.arc.launcher.data.guard.ScamDetector.checkUrl(call.args.optString("url")).suspicious
            name in WHEN_STEERED || (name.startsWith("arc_") && name != "arc_home_apps") ->
                turn.hasUntrusted && turn.introduced(args).isNotEmpty()
            else -> false
        }
    }

    /** A query string or fragment the user didn't say themselves. */
    internal fun hasHiddenPayload(url: String, userWords: String): Boolean {
        val i = url.indexOfAny(charArrayOf('?', '#'))
        if (i < 0) return false
        val payload = SafetyPolicy.words(url.substring(i + 1))
        return payload.isNotEmpty() && !SafetyPolicy.words(userWords).contains(payload)
    }
}
