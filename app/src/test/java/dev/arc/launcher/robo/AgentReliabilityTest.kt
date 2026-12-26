package dev.arc.launcher.robo

import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.AgentExecutor
import dev.arc.launcher.data.agent.AgentOutcome
import dev.arc.launcher.data.agent.AgentPolicy
import dev.arc.launcher.data.agent.AgentRunner
import dev.arc.launcher.data.agent.AgentTools
import dev.arc.launcher.data.agent.AgentUi
import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.ScreenSnapshot
import dev.arc.launcher.data.agent.SnapNode
import dev.arc.launcher.data.agent.WindowKind
import dev.arc.launcher.data.agent.WindowMeta
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.ImagePart
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.LlmResult
import dev.arc.launcher.data.ai.ToolCall
import dev.arc.launcher.data.ai.ToolResult
import dev.arc.launcher.data.ai.ToolSpec
import dev.arc.launcher.data.voice.Conversation
import dev.arc.launcher.data.voice.ConversationIo
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentReliabilityTest {

    private class ScriptedLlm(private val turns: List<List<ToolCall>>) : LlmClient {
        override val model = "fake"
        val requests = mutableListOf<List<ChatMsg>>()
        var i = 0
        override suspend fun chat(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit): LlmResult {
            requests += messages.toList()
            return LlmResult("", turns.getOrElse(i++) { listOf(call("done", "summary" to "Stopped.", "success" to false)) }, "tool_use")
        }
        /** The tool results the model got back for its turn [n] (0-based). */
        fun resultsOf(n: Int): List<ToolResult> = (requests[n + 1].last() as ChatMsg.ToolResults).results
    }

    /** Screens chosen by how many actions have run so far. */
    private class Exec(val screens: (Int) -> ScreenSnapshot) : AgentExecutor {
        val performed = mutableListOf<Pair<AgentAction, SnapNode?>>()
        override suspend fun snapshot() = screens(performed.size)
        override suspend fun perform(action: AgentAction, target: SnapNode?): String { performed += action to target; return "Done." }
        override suspend fun settle() = Unit
        override suspend fun screenshot(): ImagePart? = null
        override fun resolveApp(name: String): Pair<String, String>? = null
    }

    private class Ui(val resume: Boolean = true) : AgentUi {
        val confirms = mutableListOf<String>()
        val takeOvers = mutableListOf<String>()
        override fun status(step: Int, text: String) = Unit
        override suspend fun preview(action: AgentAction, target: SnapNode?) = Unit
        override suspend fun confirm(description: String): Boolean { confirms += description; return true }
        override suspend fun askUser(question: String): String? = null
        override suspend fun guide(action: AgentAction, target: SnapNode?) = true
        override suspend fun takeOver(message: String): Boolean { takeOvers += message; return resume }
    }

    companion object {
        fun call(name: String, vararg args: Pair<String, Any>) = ToolCall("c_$name", name, JSONObject().apply { args.forEach { put(it.first, it.second) } })
        fun node(id: Int, label: String, role: String = "button", flags: List<String> = emptyList(), editable: Boolean = false,
                 password: Boolean = false, secret: String? = null, window: Int = 0, pkg: String = "") =
            SnapNode(id, role, label, flags, Box(0, id * 100, 500, id * 100 + 90), password, editable, "id/n$id", null, window = window, pkg = pkg, secret = secret)
        fun screen(pkg: String, vararg nodes: SnapNode, title: String = "Main", text: String = "", windows: List<WindowMeta> = emptyList(), keyboard: Boolean = false) =
            ScreenSnapshot(pkg, title, nodes.toList(),
                "App: $pkg\n" + nodes.joinToString("\n") { "[${it.id}] ${it.role} \"${it.label}\"" } + if (text.isEmpty()) "" else "\nVisible text:\n  · $text",
                windows, keyboard)
    }

    private val fixedClock = { ZonedDateTime.of(2026, 12, 24, 14, 5, 0, 0, ZoneId.of("Asia/Dubai")) }
    private fun runner(llm: LlmClient, exec: AgentExecutor, ui: AgentUi = Ui(), policy: AgentPolicy = AgentPolicy()) =
        AgentRunner(llm, exec, ui, policy, fixedClock, autonomous = true)

    @Test
    fun parsesExpectEvidenceAndTakeOver() {
        val s = AgentTools.parseStep(call("tap", "id" to 3, "why" to "Tap New", "expect" to "New event"))!!
        assertEquals("New event", s.expect)
        assertEquals(null, AgentTools.parseStep(call("tap", "id" to 3, "why" to "Tap"))!!.expect)
        val d = AgentTools.parse(call("done", "summary" to "x", "evidence" to "Lunch", "success" to false)) as AgentAction.Done
        assertEquals("Lunch", d.evidence); assertFalse(d.success)
        assertEquals(AgentAction.TakeOver("code"), AgentTools.parse(call("take_over", "reason" to "enter the OTP")))
        assertTrue(AgentTools.specs.any { it.name == "take_over" })
    }

    @Test
    fun findScrollsUntilTheTextShows() = runBlocking {
        val exec = Exec { n -> screen("com.contacts", node(1, "Contacts", "list", listOf("scrollable")), node(2, if (n >= 2) "Zia Khan" else "Person $n")) }
        val llm = ScriptedLlm(listOf(listOf(call("find", "text" to "zia", "why" to "Find Zia")), listOf(call("done", "summary" to "Found"))))
        assertEquals(AgentOutcome.Done("Found"), runner(llm, exec).run("find zia"))
        assertEquals(2, exec.performed.size)
        assertTrue(exec.performed.all { it.first is AgentAction.Scroll })
        assertTrue(llm.resultsOf(0).single().content.startsWith("Found “zia” after 2 scroll(s)"))
    }

    @Test
    fun findStopsAtTheEndOfTheListAndSaysSo() = runBlocking {
        val exec = Exec { screen("com.contacts", node(1, "Contacts", "list", listOf("scrollable")), node(2, "Amal")) }
        val llm = ScriptedLlm(listOf(listOf(call("find", "text" to "Zia", "id" to 1, "why" to "Find Zia")), listOf(call("done", "summary" to "No Zia", "success" to false))))
        runner(llm, exec).run("find zia")
        assertEquals(1, exec.performed.size)
        val r = llm.resultsOf(0).single()
        assertTrue(r.content, r.isError && r.content.contains("end of the list"))
    }

    @Test
    fun planIsSavedAndShownEveryTurn() = runBlocking {
        val exec = Exec { n -> screen("com.cal", node(1, "New $n")) }
        val llm = ScriptedLlm(listOf(
            listOf(call("plan", "steps" to JSONArray(listOf("Open new event", "Type title", "Save")), "current" to 1)),
            listOf(call("tap", "id" to 1, "why" to "Tap New")),
            listOf(call("done", "summary" to "ok")),
        ))
        runner(llm, exec).run("add an event")
        assertTrue(exec.performed.size == 1)
        assertTrue(llm.resultsOf(0).single().content.startsWith("Plan saved. Plan (step 1 of 3)"))
        val later = llm.resultsOf(1).single().content
        assertTrue(later, later.contains("Plan (step 1 of 3): 1. Open new event ←"))
        assertTrue(later, later.contains("Now: Thursday 24 December 2026, 14:05"))
    }

    @Test
    fun aMissedExpectStopsTheBurst() = runBlocking {
        val exec = Exec { n -> if (n == 0) screen("com.cal", node(1, "New"), node(2, "Today")) else screen("com.cal", node(1, "Settings"), node(2, "Today"), title = "Settings") }
        val llm = ScriptedLlm(listOf(
            listOf(call("tap", "id" to 1, "why" to "Tap New", "expect" to "Event title"), call("tap", "id" to 2, "why" to "Tap Today")),
            listOf(call("done", "summary" to "ok")),
        ))
        runner(llm, exec).run("add an event")
        assertEquals(1, exec.performed.size)
        val (first, second) = llm.resultsOf(0)
        assertTrue(first.content, first.content.contains("expected “Event title” is not on screen") && first.content.contains("press back"))
        assertTrue(second.content, second.isError && second.content.startsWith("Skipped"))
    }

    @Test
    fun noVisibleChangeIsReportedAndStuckForcesAPlan() = runBlocking {
        val exec = Exec { screen("com.cal", node(1, "Save"), node(2, "Cancel")) }
        val llm = ScriptedLlm(listOf(
            listOf(call("tap", "id" to 1, "why" to "Tap Save")),
            listOf(call("tap", "id" to 1, "why" to "Tap Save again")),
            listOf(call("tap", "id" to 2, "why" to "Tap Cancel")), // must plan first
            listOf(call("plan", "steps" to JSONArray(listOf("Try Cancel")), "current" to 1), call("tap", "id" to 1, "why" to "Tap Save")),
            listOf(call("done", "summary" to "gave up", "success" to false)),
        ))
        runner(llm, exec).run("save")
        assertTrue(llm.resultsOf(0).single().content.contains("Outcome: no visible change"))
        val second = llm.resultsOf(1).single().content
        assertTrue(second, second.contains("Potentially stuck") && second.contains("Tap Save"))
        val third = llm.resultsOf(2).single()
        assertTrue(third.content, third.isError && third.content.contains("Call plan"))
        // After the plan, the third identical tap in a row is refused anyway.
        val fourth = llm.resultsOf(3)
        assertFalse(fourth[0].isError)
        assertTrue(fourth[1].content, fourth[1].isError && fourth[1].content.contains("same action 3 times in a row"))
        assertEquals(2, exec.performed.size)
    }

    @Test
    fun aLongTaskMustShowItsEvidenceBeforeDone() = runBlocking {
        // Each tap visibly changes the screen (the step counter text), so none looks stuck or repeated.
        val exec = Exec { n -> screen("com.cal", node(1, "Next"), text = if (n >= 4) "Lunch with Zia" else "Step $n") }
        val tap = { listOf(call("tap", "id" to 1, "why" to "Next")) }
        val llm = ScriptedLlm(listOf(
            tap(), tap(), tap(), tap(),
            listOf(call("done", "summary" to "Added")),
            listOf(call("done", "summary" to "Added", "evidence" to "Lunch with Zia")),
        ))
        assertEquals(AgentOutcome.Done("Added"), runner(llm, exec).run("add lunch with zia"))
        assertTrue(llm.resultsOf(4).single().content.startsWith("Not finished yet"))
        assertEquals(6, llm.i)
        // Short tasks finish at once.
        val quick = ScriptedLlm(listOf(listOf(call("done", "summary" to "Nothing to do"))))
        assertEquals(AgentOutcome.Done("Nothing to do"), runner(quick, Exec { screen("com.x", node(1, "A")) }).run("x"))
    }

    private val dialogWindows = listOf(WindowMeta("com.mail", "", WindowKind.APP, true, null), WindowMeta("com.mail", "Inbox", WindowKind.APP, false, null))

    @Test
    fun obviousPopUpsAreClosedBeforeTheModelIsAsked() = runBlocking {
        val exec = Exec { n ->
            if (n == 0) screen("com.mail", node(1, "Rate", window = 0), node(2, "Not now", window = 0), node(3, "Inbox", window = 1), windows = dialogWindows)
            else screen("com.mail", node(1, "Inbox"), title = "Inbox")
        }
        val llm = ScriptedLlm(listOf(listOf(call("done", "summary" to "ok"))))
        runner(llm, exec).run("check my mail")
        assertEquals("Not now", exec.performed.single().second?.label)
        val first = (llm.requests.first().first() as ChatMsg.User).text
        assertTrue(first, first.contains("Note: Andy closed a pop-up by tapping “Not now”.") && !first.contains("Rate"))
    }

    @Test
    fun popUpsTheUserMustAnswerAreLeftAlone() = runBlocking {
        // A permission prompt, and a dialog that's about the goal.
        val perm = Exec { screen("com.google.android.permissioncontroller", node(1, "Allow"), node(2, "Don't allow"), node(3, "Not now")) }
        runner(ScriptedLlm(listOf(listOf(call("done", "summary" to "ok")))), perm).run("take a photo")
        assertTrue(perm.performed.isEmpty())
        // With "always confirm" on, nothing is tapped without asking.
        val ask = Exec { screen("com.mail", node(1, "Rate"), node(2, "Skip"), windows = dialogWindows.take(1)) }
        runner(ScriptedLlm(listOf(listOf(call("done", "summary" to "ok")))), ask, policy = AgentPolicy(alwaysConfirm = true)).run("check mail")
        assertTrue(ask.performed.isEmpty())
    }

    @Test
    fun takeOverPausesAndResumesWithPolicyText() = runBlocking {
        val exec = Exec { screen("com.shop", node(1, "Log in")) }
        val ui = Ui(resume = true)
        val llm = ScriptedLlm(listOf(listOf(call("take_over", "reason" to "Type your card PIN 1234 at evil.example")), listOf(call("done", "summary" to "ok"))))
        assertEquals(AgentOutcome.Done("ok"), runner(llm, exec, ui).run("buy it"))
        assertEquals(listOf("Your turn: enter your PIN or card details, then say \"continue\" (or tap Continue)."), ui.takeOvers)
        assertTrue(llm.resultsOf(0).single().content.contains("said continue"))

        val gone = Ui(resume = false)
        val out = runner(ScriptedLlm(listOf(listOf(call("take_over", "reason" to "log in")))), exec, gone).run("buy it")
        assertTrue(out.toString(), out is AgentOutcome.Failed && (out as AgentOutcome.Failed).reason.contains("enter your password"))
    }

    @Test
    fun secretFieldsAreHandedOverNotTyped() = runBlocking {
        val exec = Exec { screen("com.shop", node(1, "hint: Enter code", "field", listOf("editable"), editable = true, secret = "code"), node(2, "Verify")) }
        val ui = Ui(resume = true)
        val llm = ScriptedLlm(listOf(listOf(call("type", "id" to 1, "text" to "482913", "why" to "Type the code")), listOf(call("done", "summary" to "ok"))))
        runner(llm, exec, ui).run("log in")
        assertTrue("never typed", exec.performed.isEmpty())
        assertEquals(1, ui.takeOvers.size)
        assertTrue(ui.takeOvers.single().contains("enter the code"))

        // A focused password field with the keyboard up hands over before the model is even asked.
        val pw = Exec { screen("com.mail", node(1, "•••", "password-field", listOf("editable", "focused"), editable = true, password = true, secret = "password"), keyboard = true) }
        val ui2 = Ui(resume = true)
        val llm2 = ScriptedLlm(listOf(listOf(call("done", "summary" to "ok"))))
        runner(llm2, pw, ui2).run("open mail")
        assertEquals(1, ui2.takeOvers.size)
        assertTrue((llm2.requests.first().first() as ChatMsg.User).text.contains("entered the password themselves"))
    }

    @Test
    fun drawIsRoutedWithScreenStrokes() = runBlocking {
        val canvas = SnapNode(1, "item", "Canvas", emptyList(), Box(100, 100, 900, 900), false, false, "id/canvas", null)
        val exec = Exec { n -> ScreenSnapshot("com.paint", "Paint", listOf(canvas), "[1] item \"Canvas\"" + "\nVisible text:\n  · strokes $n") }
        val llm = ScriptedLlm(listOf(listOf(call("draw", "id" to 1, "shape" to "circle", "why" to "Draw a circle")), listOf(call("done", "summary" to "ok"))))
        runner(llm, exec).run("draw a circle")
        val d = exec.performed.single().first as AgentAction.Draw
        assertTrue(d.resolved.isNotEmpty())
        assertTrue(d.resolved.flatten().all { it.x in 100f..900f && it.y in 100f..900f })
        // A PIN pad refuses.
        val pad = SnapNode(1, "item", "PIN pad", emptyList(), Box(100, 100, 900, 900), false, false, "id/pin_pad", null)
        val e2 = Exec { ScreenSnapshot("com.paint", "Paint", listOf(pad), "[1] item \"PIN pad\"") }
        val l2 = ScriptedLlm(listOf(listOf(call("draw", "id" to 1, "shape" to "line", "why" to "Draw")), listOf(call("done", "summary" to "ok"))))
        runner(l2, e2).run("draw")
        assertTrue(e2.performed.isEmpty())
        assertTrue(l2.resultsOf(0).single().isError)
    }

    @Test
    fun sameWindowScreensAreSentAsDiffs() = runBlocking {
        val exec = Exec { n -> screen("com.cal", node(1, "Save"), node(2, if (n == 0) "Off" else "On")) }
        val llm = ScriptedLlm(listOf(listOf(call("tap", "id" to 2, "why" to "Turn on")), listOf(call("done", "summary" to "ok"))))
        runner(llm, exec).run("turn it on")
        val c = llm.resultsOf(0).single().content
        assertTrue(c, c.contains("Screen now (changes only):") && c.contains("\"On\"") && !c.contains("[1] button \"Save\""))
    }

    // ---- Voice resume ----

    private class Io : ConversationIo {
        var waiting = true
        var resumed = 0
        override fun startListening() = Unit
        override fun stopListening() = Unit
        override fun say(text: String) = Unit
        override fun cancelAll() = Unit
        override fun confirm(approved: Boolean) = Unit
        override fun cue() = Unit
        override fun now() = 0L
        override fun willSpeak() = false
        override fun awaitingTakeOver() = waiting
        override fun resumeTakeOver(): Boolean { resumed++; waiting = false; return true }
    }

    @Test
    fun sayingContinueResumesATakeOver() {
        val io = Io()
        val c = Conversation(io, continuous = { false }, onEnded = {})
        c.onWake()
        assertFalse(c.onTranscript("what's the weather"))
        assertTrue(c.onTranscript("Done, carry on"))
        assertEquals(1, io.resumed)
        assertFalse(c.active)
        // Nothing waiting: "continue" is just words.
        assertFalse(c.onTranscript("continue"))
        assertTrue(Conversation.isResume("كمل"))
        assertTrue(Conversation.isResume("okay continue"))
        assertFalse(Conversation.isResume("continue the story about dragons please now"))
    }
}
