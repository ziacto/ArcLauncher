package dev.arc.launcher.robo

import dev.arc.launcher.BuildFlags
import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.AgentExecutor
import dev.arc.launcher.data.agent.AgentOutcome
import dev.arc.launcher.data.agent.AgentPolicy
import dev.arc.launcher.data.agent.AgentRunner
import dev.arc.launcher.data.agent.AgentUi
import dev.arc.launcher.data.agent.Autonomy
import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.ScreenContext
import dev.arc.launcher.data.agent.ScreenSnapshot
import dev.arc.launcher.data.agent.SnapNode
import dev.arc.launcher.data.agent.UserCommand
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.ImagePart
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.LlmResult
import dev.arc.launcher.data.ai.ToolCall
import dev.arc.launcher.data.ai.ToolSpec
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.coroutines.coroutineContext

/**
 * The Play build ([BuildFlags.AUTONOMOUS_AGENT] = false): every agent task runs in guide mode and no tap, typing,
 * scroll, swipe, drawing or system key is ever dispatched for the model. Only open_app (an intent) runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GuideOnlyAgentTest {

    private class ScriptedLlm(private val turns: List<List<ToolCall>>) : LlmClient {
        override val model = "fake"
        val requests = mutableListOf<List<ChatMsg>>()
        private var i = 0
        override suspend fun chat(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit): LlmResult {
            requests += messages.toList()
            return LlmResult("", turns.getOrElse(i++) { listOf(call("done", "summary" to "Stopped.")) }, "tool_use")
        }
    }

    /** Records every action the runner asks it to perform: in the Play build only OpenApp may appear. */
    private class RecordingExec : AgentExecutor {
        val performed = mutableListOf<AgentAction>()
        /** Bumped each time the user does a step, so the screen visibly changes like a real app. */
        var step = 0
        override suspend fun snapshot() = ScreenSnapshot(
            "com.google.android.youtube", "Settings $step",
            listOf(
                SnapNode(1, "field", "Search", listOf("editable"), Box(0, 0, 100, 40), false, true, "id/search", null),
                SnapNode(2, "button", "Dark theme", emptyList(), Box(0, 50, 100, 90), false, false, "id/dark", null),
                SnapNode(3, "list", "Settings list", listOf("scrollable"), Box(0, 100, 100, 900), false, false, "id/list", null),
                SnapNode(4, "text", "Page $step", emptyList(), Box(0, 910, 100, 950), false, false, "id/page", null),
            ),
            "[1] field \"Search\"\n[2] button \"Dark theme\"\n[3] list \"Settings list\"\n[4] text \"Page $step\"",
        )
        override suspend fun perform(action: AgentAction, target: SnapNode?): String { performed += action; return "ok" }
        override suspend fun settle() = Unit
        override suspend fun screenshot(): ImagePart? = null
        override fun resolveApp(name: String) = if (name.contains("you", true)) "YouTube" to "com.google.android.youtube" else null
    }

    /** Guide UI: records what it pointed at, and the user always does the step. */
    private class GuideUi(private val onStep: () -> Unit = {}) : AgentUi {
        val guided = mutableListOf<AgentAction>()
        val takeOvers = mutableListOf<String>()
        override fun status(step: Int, text: String) = Unit
        override suspend fun preview(action: AgentAction, target: SnapNode?) = Unit
        override suspend fun confirm(description: String) = true
        override suspend fun askUser(question: String) = "yes"
        override suspend fun guide(action: AgentAction, target: SnapNode?): Boolean { guided += action; onStep(); return true }
        override suspend fun takeOver(message: String): Boolean { takeOvers += message; return true }
    }

    companion object {
        fun call(name: String, vararg args: Pair<String, Any>) =
            ToolCall("c_$name", name, JSONObject().apply { args.forEach { put(it.first, it.second) } })
    }

    @Test
    fun thePlayBuildIsGuideOnly() {
        assertFalse(BuildFlags.AUTONOMOUS_AGENT)
        assertFalse(Autonomy.enabled)
        // run_task's guide=false (or no setting) still runs guided.
        assertTrue(Autonomy.guide(false))
        assertTrue(Autonomy.guide(true))
    }

    @Test
    fun runTaskWithGuideOffStillOnlyPointsAndDispatchesNoGesture() = runBlocking {
        val llm = ScriptedLlm(listOf(
            listOf(call("open_app", "name" to "YouTube", "why" to "Open YouTube")),
            listOf(call("tap", "id" to 2, "why" to "Tap Dark theme")),
            listOf(call("type", "id" to 1, "text" to "dark", "why" to "Type dark")),
            listOf(call("long_press", "id" to 2, "why" to "Long-press Dark theme")),
            listOf(call("scroll", "id" to 3, "direction" to "down", "why" to "Scroll down")),
            listOf(call("swipe", "x1" to 50, "y1" to 800, "x2" to 50, "y2" to 200, "why" to "Swipe up")),
            listOf(call("press", "button" to "back", "why" to "Press Back")),
            listOf(call("find", "text" to "Dark theme", "why" to "Find Dark theme")),
            listOf(call("done", "summary" to "Dark theme is on.")),
        ))
        val exec = RecordingExec()
        val ui = GuideUi { exec.step++ }
        // Exactly how AgentController.start builds it: no autonomous argument, and the user's guide setting off.
        val out = AgentRunner(llm, exec, ui, AgentPolicy(guide = false)).run("turn on dark mode in YouTube")

        assertTrue("$out", out is AgentOutcome.Done)
        // The only thing done for the user is opening the app (an intent, not an accessibility action).
        assertTrue("performed: ${exec.performed}", exec.performed.all { it is AgentAction.OpenApp })
        assertEquals(1, exec.performed.size)
        // Every screen step was pointed at for the user instead.
        val kinds = ui.guided.map { it::class.simpleName }
        for (k in listOf("Tap", "Type", "LongPress", "Scroll", "Swipe", "Global")) assertTrue("$k not guided: $kinds", k in kinds)
        // find becomes a guided scroll, never an automatic one.
        assertTrue(ui.guided.count { it is AgentAction.Scroll } >= 2)
    }

    @Test
    fun theModelIsToldItIsGuiding() = runBlocking {
        val llm = ScriptedLlm(listOf(listOf(call("done", "summary" to "ok"))))
        AgentRunner(llm, RecordingExec(), GuideUi(), AgentPolicy()).run("show me")
        val first = (llm.requests.first().first() as ChatMsg.User).toString()
        assertTrue(first, "Guide mode" in first)
    }

    @Test
    fun drawingIsNeverDoneForTheUser() = runBlocking {
        val llm = ScriptedLlm(listOf(
            listOf(call("draw", "shape" to "heart", "rect" to JSONObject().put("x", 0).put("y", 100).put("w", 100).put("h", 100), "why" to "Draw a heart")),
            listOf(call("done", "summary" to "Explained.")),
        ))
        val exec = RecordingExec()
        AgentRunner(llm, exec, GuideUi(), AgentPolicy()).run("draw a heart")
        assertTrue(exec.performed.isEmpty())
    }

    @Test
    fun takeOverStillHandsThePhoneToTheUser() = runBlocking {
        val llm = ScriptedLlm(listOf(
            listOf(call("take_over", "reason" to "password", "why" to "Your password")),
            listOf(call("done", "summary" to "Signed in.")),
        ))
        val exec = RecordingExec()
        val ui = GuideUi()
        val out = AgentRunner(llm, exec, ui, AgentPolicy()).run("sign me in")
        assertEquals(AgentOutcome.Done("Signed in."), out)
        assertEquals(1, ui.takeOvers.size)
        assertTrue(exec.performed.isEmpty())
    }

    @Test
    fun theExecutorGateAllowsOnlyIntentsAndDirectUserCommands() = runBlocking {
        val screenActions = listOf(
            AgentAction.Tap(1, "Tap"), AgentAction.LongPress(1, "Hold"), AgentAction.Type(1, "x", "Type"),
            AgentAction.Scroll(null, "down", "Scroll"), AgentAction.Swipe(0, 0, 1, 1, "Swipe"), AgentAction.Global("back", "Back"),
        )
        // A model's pick: refused (AndroidExecutor.perform throws Autonomy.REFUSED before touching the screen).
        for (a in screenActions) assertFalse("$a", Autonomy.mayPerform(a, userCommand = false))
        // Opening an app is an intent, not an accessibility action.
        assertTrue(Autonomy.mayPerform(AgentAction.OpenApp("YouTube", "Open YouTube"), userCommand = false))
        // A voice-mouse click or a spoken "scroll down" is one direct user command.
        for (a in screenActions) assertTrue("$a", Autonomy.mayPerform(a, userCommand = true))
        // The marker the executor reads is only present inside a user command.
        assertFalse(coroutineContext[UserCommand.Key] != null)
        assertTrue(withContext(UserCommand) { coroutineContext[UserCommand.Key] != null })
    }

    @Test
    fun singleScreenToolsShowWhereInsteadOfTapping() = runBlocking {
        val save = SnapNode(2, "button", "Save", emptyList(), Box(0, 0, 10, 10), false, false, "id/save", null)
        val o = ScreenContext.showWhere(AgentAction.Tap(2, "Tap Save"), save)
        assertFalse(o.isError)
        assertTrue(o.message, "Tap Save" in o.message && "taps it themselves" in o.message)
        val field = SnapNode(1, "field", "Message", listOf("editable"), Box(0, 0, 10, 10), false, true, "id/entry", null)
        val t = ScreenContext.showWhere(AgentAction.Type(1, "on my way", "Type in Message"), field)
        assertTrue(t.message, "on my way" in t.message && "Message" in t.message)
    }
}
