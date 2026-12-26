package dev.arc.launcher.robo

import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.AgentExecutor
import dev.arc.launcher.data.agent.AgentOutcome
import dev.arc.launcher.data.agent.AgentPolicy
import dev.arc.launcher.data.agent.AgentRunner
import dev.arc.launcher.data.agent.AgentUi
import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.ScreenSnapshot
import dev.arc.launcher.data.agent.SnapNode
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.ImagePart
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.LlmResult
import dev.arc.launcher.data.ai.ToolCall
import dev.arc.launcher.data.ai.ToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentRunnerTest {

    /** Replays scripted tool calls; records every request it saw. */
    private class ScriptedLlm(private val turns: List<List<ToolCall>>, private val delayMs: Long = 0) : LlmClient {
        override val model = "fake"
        val requests = mutableListOf<List<ChatMsg>>()
        var i = 0
        override suspend fun chat(system: String, messages: List<ChatMsg>, tools: List<ToolSpec>, onText: (String) -> Unit): LlmResult {
            requests += messages.toList()
            if (delayMs > 0) delay(delayMs)
            val calls = turns.getOrElse(i++) { listOf(call("tap", "id" to 1, "why" to "Tap again")) }
            return LlmResult("", calls, "tool_use")
        }
    }

    private class FakeExec(var pkg: String = "com.whatsapp") : AgentExecutor {
        val performed = mutableListOf<AgentAction>()
        override suspend fun snapshot() = ScreenSnapshot(
            pkg, "Chat",
            listOf(
                SnapNode(1, "field", "hint: Message", listOf("editable"), Box(0, 0, 10, 10), false, true, "id/entry", null),
                SnapNode(2, "button", "Send", emptyList(), Box(10, 0, 20, 10), false, false, "id/send", null),
            ),
            "[1] field \"hint: Message\"\n[2] button \"Send\"",
        )
        override suspend fun perform(action: AgentAction, target: SnapNode?): String { performed += action; return "ok" }
        override suspend fun settle() = Unit
        override suspend fun screenshot(): ImagePart? = null
        override fun resolveApp(name: String) = if (name.contains("whats", true)) "WhatsApp" to "com.whatsapp" else null
    }

    private class FakeUi(val approve: Boolean = true) : AgentUi {
        val confirms = mutableListOf<String>()
        override fun status(step: Int, text: String) = Unit
        override suspend fun preview(action: AgentAction, target: SnapNode?) = Unit
        override suspend fun confirm(description: String): Boolean { confirms += description; return approve }
        override suspend fun askUser(question: String) = "Sara"
        override suspend fun guide(action: AgentAction, target: SnapNode?) = true
    }

    companion object {
        fun call(name: String, vararg args: Pair<String, Any>) = ToolCall("c_$name", name, JSONObject().apply { args.forEach { put(it.first, it.second) } })
    }

    /** After its first action the screen renumbers (and later loses) elements, like a real app re-layout. */
    private class ShiftingExec(private val dropSendAfter: Int = Int.MAX_VALUE) : AgentExecutor {
        val targets = mutableListOf<String?>()
        private var actions = 0
        override suspend fun snapshot(): ScreenSnapshot {
            val field = SnapNode(1, "field", "Title", listOf("editable"), Box(0, 0, 10, 10), false, true, "id/title", null)
            val save = SnapNode(2, "button", "Save", emptyList(), Box(10, 0, 20, 10), false, false, "id/save", null)
            val nodes = when {
                actions == 0 -> listOf(field, save)
                actions >= dropSendAfter -> listOf(field.copy(id = 1))
                else -> listOf(save.copy(id = 1), field.copy(id = 2)) // same things, new numbers
            }
            return ScreenSnapshot("com.google.android.calendar", "Event", nodes, nodes.joinToString("\n") { "[${it.id}] ${it.role} \"${it.label}\"" })
        }
        override suspend fun perform(action: AgentAction, target: SnapNode?): String { actions++; targets += target?.label; return "ok" }
        override suspend fun settle() = Unit
        override suspend fun screenshot(): ImagePart? = null
        override fun resolveApp(name: String): Pair<String, String>? = null
    }

    @Test
    fun aBurstFollowsElementsAcrossRenumbering() = runBlocking {
        val exec = ShiftingExec()
        val llm = ScriptedLlm(listOf(
            listOf(
                call("type", "id" to 1, "text" to "Meeting with Zia", "why" to "Type the title"),
                call("tap", "id" to 2, "why" to "Tap Save"),
            ),
            listOf(call("done", "summary" to "Saved")),
        ))
        val out = AgentRunner(llm, exec, FakeUi(), AgentPolicy(), autonomous = true).run("add a meeting")
        assertEquals(AgentOutcome.Done("Saved"), out)
        // [2] meant Save on the planned screen; after renumbering Save is [1] but the burst still hits Save.
        assertEquals(listOf("Title", "Save"), exec.targets)
        assertEquals(2, llm.requests.size) // both actions cost one model call
    }

    @Test
    fun aBurstStopsWhenItsTargetIsGone() = runBlocking {
        val exec = ShiftingExec(dropSendAfter = 1)
        val llm = ScriptedLlm(listOf(
            listOf(
                call("type", "id" to 1, "text" to "Meeting", "why" to "Type the title"),
                call("tap", "id" to 2, "why" to "Tap Save"),
            ),
            listOf(call("done", "summary" to "Stopped")),
        ))
        AgentRunner(llm, exec, FakeUi(), AgentPolicy(), autonomous = true).run("add a meeting")
        assertEquals(listOf("Title"), exec.targets) // never tapped a wrong element in Save's old place
        val skipped = (llm.requests[1].last() as ChatMsg.ToolResults).results.last()
        assertTrue(skipped.content, skipped.isError && "gone" in skipped.content)
    }

    @Test
    fun reachesDoneAndConfirmsTheSend() = runBlocking {
        val llm = ScriptedLlm(listOf(
            listOf(call("type", "id" to 1, "text" to "I'm late", "why" to "Type the message")),
            listOf(call("tap", "id" to 2, "why" to "Tap Send")),
            listOf(call("done", "summary" to "Sent.")),
        ))
        val exec = FakeExec(); val ui = FakeUi(approve = true)
        val out = AgentRunner(llm, exec, ui, AgentPolicy(), autonomous = true).run("tell Sara I'm late")
        assertEquals(AgentOutcome.Done("Sent."), out)
        assertEquals(2, exec.performed.size)
        assertEquals(1, ui.confirms.size) // only the Send needed a yes
        // The newest screen rides along each turn (as a diff when the window stayed the same).
        assertTrue((llm.requests.last().last() as ChatMsg.ToolResults).results.last().content.contains("Screen now"))
    }

    @Test
    fun declinedConfirmationDoesNotAct() = runBlocking {
        val llm = ScriptedLlm(listOf(listOf(call("tap", "id" to 2, "why" to "Tap Send")), listOf(call("done", "summary" to "Cancelled."))))
        val exec = FakeExec()
        val out = AgentRunner(llm, exec, FakeUi(approve = false), AgentPolicy(), autonomous = true).run("send it")
        assertEquals(AgentOutcome.Done("Cancelled."), out)
        assertTrue(exec.performed.isEmpty())
        val result = (llm.requests[1].last() as ChatMsg.ToolResults).results.single()
        assertTrue(result.isError && result.content.contains("declined"))
    }

    /** Each tap visibly changes the screen (a counter), so nothing looks stuck or repeated. */
    private class CountingExec : AgentExecutor {
        private var n = 0
        override suspend fun snapshot(): ScreenSnapshot {
            val b = SnapNode(1, "button", "More", emptyList(), Box(0, 0, 10, 10), false, false, "id/more", null)
            return ScreenSnapshot("com.example", "List", listOf(b), "[1] button \"More\"\nVisible text:\n  · Count $n")
        }
        override suspend fun perform(action: AgentAction, target: SnapNode?): String { n++; return "ok" }
        override suspend fun settle() = Unit
        override suspend fun screenshot(): ImagePart? = null
        override fun resolveApp(name: String): Pair<String, String>? = null
    }

    @Test
    fun stopsAtTheStepBudget() = runBlocking {
        val llm = ScriptedLlm(emptyList()) // taps [1] forever
        val out = AgentRunner(llm, CountingExec(), FakeUi(), AgentPolicy(maxSteps = 5), autonomous = true).run("loop")
        assertTrue(out is AgentOutcome.Failed && (out as AgentOutcome.Failed).reason.contains("5 steps"))
        assertEquals(5, llm.i)
    }

    @Test
    fun threeFailedStepsInARowEndTheTask() = runBlocking {
        val llm = ScriptedLlm(List(5) { listOf(call("tap", "id" to 99, "why" to "Tap ghost")) })
        val out = AgentRunner(llm, FakeExec(), FakeUi(), AgentPolicy(), autonomous = true).run("ghost")
        assertTrue(out is AgentOutcome.Failed)
        assertEquals(3, llm.i)
    }

    @Test
    fun blockedAppsAreHiddenAndRefused() = runBlocking {
        val llm = ScriptedLlm(listOf(listOf(call("tap", "id" to 1, "why" to "Tap")), listOf(call("done", "summary" to "Can't."))))
        val exec = FakeExec(pkg = "com.chase.mobilebanking")
        AgentRunner(llm, exec, FakeUi(), AgentPolicy(), autonomous = true).run("check balance")
        val first = (llm.requests.first().first() as ChatMsg.User).text
        assertTrue(first.contains("never-touch list") && !first.contains("Send"))
        assertTrue(exec.performed.isEmpty())
    }

    @Test
    fun guideModeWaitsForTheUserInsteadOfActing() = runBlocking {
        val llm = ScriptedLlm(listOf(listOf(call("tap", "id" to 1, "why" to "Tap the message box")), listOf(call("done", "summary" to "Shown."))))
        val exec = FakeExec()
        AgentRunner(llm, exec, FakeUi(), AgentPolicy(guide = true)).run("show me")
        assertTrue(exec.performed.isEmpty())
    }

    @Test
    fun cancellationStopsTheLoop() = runBlocking {
        val llm = ScriptedLlm(emptyList(), delayMs = 50)
        val job = async { AgentRunner(llm, FakeExec(), FakeUi(), AgentPolicy(), autonomous = true).run("forever") }
        delay(120)
        job.cancel()
        try { job.await(); fail("should be cancelled") } catch (_: CancellationException) {}
        assertTrue(llm.i < 25)
    }
}
