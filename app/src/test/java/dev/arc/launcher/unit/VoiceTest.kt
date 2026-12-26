package dev.arc.launcher.unit

import dev.arc.launcher.data.ai.MusePhase
import dev.arc.launcher.data.voice.Conversation
import dev.arc.launcher.data.voice.ConversationIo
import dev.arc.launcher.data.voice.EnergyVad
import dev.arc.launcher.data.voice.FRAME_SAMPLES
import dev.arc.launcher.data.voice.ListenState
import dev.arc.launcher.data.voice.SAMPLE_RATE
import dev.arc.launcher.data.voice.SpokenIntent
import dev.arc.launcher.data.voice.SpokenReply
import dev.arc.launcher.data.voice.VoiceConditions
import dev.arc.launcher.data.voice.VoiceMode
import dev.arc.launcher.data.voice.VoicePolicy
import dev.arc.launcher.data.voice.VoiceSettings
import dev.arc.launcher.data.voice.VoskWakeWord
import dev.arc.launcher.data.voice.WakePipeline
import dev.arc.launcher.data.voice.WakeWordEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class VoiceTest {

    // ---- Policy / mode state machine ----

    private val base = VoiceConditions(
        mode = VoiceMode.WAKE_ALWAYS, micPermission = true, modelReady = true, arcVisible = true, unlocked = true,
        screenOn = true, charging = false, batteryPct = 80, lowBatteryPause = true, micBusyElsewhere = false,
        inCall = false, userPaused = false, conversationActive = false,
    )

    @Test fun policyListensOnlyWhenEverythingAllows() {
        assertEquals(ListenState.LISTENING, VoicePolicy.decide(base))
        assertEquals(ListenState.OFF, VoicePolicy.decide(base.copy(mode = VoiceMode.OFF)))
        assertEquals(ListenState.OFF, VoicePolicy.decide(base.copy(mode = VoiceMode.HOLD)))
        assertEquals(ListenState.NO_PERMISSION, VoicePolicy.decide(base.copy(micPermission = false)))
        assertEquals(ListenState.NO_MODEL, VoicePolicy.decide(base.copy(modelReady = false)))
        assertEquals(ListenState.IN_CALL, VoicePolicy.decide(base.copy(inCall = true)))
        assertEquals(ListenState.MIC_BUSY, VoicePolicy.decide(base.copy(micBusyElsewhere = true)))
        assertEquals(ListenState.LOCKED, VoicePolicy.decide(base.copy(unlocked = false)))
        assertEquals(ListenState.LOCKED, VoicePolicy.decide(base.copy(screenOn = false)))
        assertEquals(ListenState.CONVERSATION, VoicePolicy.decide(base.copy(conversationActive = true)))
        assertEquals(ListenState.USER_PAUSED, VoicePolicy.decide(base.copy(userPaused = true)))
    }

    @Test fun modesGateOnScreenAndCharging() {
        val onScreen = base.copy(mode = VoiceMode.WAKE_ON_SCREEN)
        assertEquals(ListenState.LISTENING, VoicePolicy.decide(onScreen))
        assertEquals(ListenState.NOT_ON_HOME, VoicePolicy.decide(onScreen.copy(arcVisible = false)))
        val charging = base.copy(mode = VoiceMode.WAKE_CHARGING)
        assertEquals(ListenState.NOT_CHARGING, VoicePolicy.decide(charging))
        assertEquals(ListenState.LISTENING, VoicePolicy.decide(charging.copy(charging = true)))
        assertEquals(ListenState.LISTENING, VoicePolicy.decide(base.copy(arcVisible = false))) // ALWAYS ignores visibility
    }

    @Test fun lowBatteryPausesUnlessChargingOrDisabled() {
        assertEquals(ListenState.LOW_BATTERY, VoicePolicy.decide(base.copy(batteryPct = 14)))
        assertEquals(ListenState.LISTENING, VoicePolicy.decide(base.copy(batteryPct = 15)))
        assertEquals(ListenState.LISTENING, VoicePolicy.decide(base.copy(batteryPct = 5, charging = true)))
        assertEquals(ListenState.LISTENING, VoicePolicy.decide(base.copy(batteryPct = 5, lowBatteryPause = false)))
    }

    // ---- Spoken replies ----

    @Test fun parsesYesNoStopAndPassesEverythingElse() {
        listOf("yes", "Yeah!", "ok", "go ahead", "send it", "yes please send it").forEach { assertEquals(it, SpokenIntent.YES, SpokenReply.parse(it)) }
        listOf("no", "nope", "don't send", "not now", "no thanks").forEach { assertEquals(it, SpokenIntent.NO, SpokenReply.parse(it)) }
        listOf("stop", "Cancel.", "be quiet", "stop it").forEach { assertEquals(it, SpokenIntent.STOP, SpokenReply.parse(it)) }
        listOf("what's the weather tomorrow", "open youtube", "", "yes I want to know why the sky is blue today").forEach {
            assertEquals(it, SpokenIntent.OTHER, SpokenReply.parse(it))
        }
    }

    @Test fun mixedUtterancesLetTheRefusalWin() {
        // A "yes" word followed by a change of mind is a no (or a stop), wherever the refusal sits.
        assertEquals(SpokenIntent.NO, SpokenReply.parse("ok no"))
        assertEquals(SpokenIntent.NO, SpokenReply.parse("okay don't send"))
        assertEquals(SpokenIntent.NO, SpokenReply.parse("yeah no wait"))
        assertEquals(SpokenIntent.NO, SpokenReply.parse("sure, not now"))
        assertEquals(SpokenIntent.STOP, SpokenReply.parse("yes stop"))
        assertEquals(SpokenIntent.STOP, SpokenReply.parse("ok cancel that"))
        // A plain yes with politeness stays a yes.
        assertEquals(SpokenIntent.YES, SpokenReply.parse("yes please"))
        assertEquals(SpokenIntent.YES, SpokenReply.parse("Okay, go ahead."))
        // Longer sentences that merely contain "no" are questions for the AI, not answers.
        assertEquals(SpokenIntent.OTHER, SpokenReply.parse("no idea what the weather is like in Dubai today"))
    }

    @Test fun phraseNormalisationAndMatching() {
        assertEquals("hey muse", VoiceSettings.normalizePhrase("  Hey,   MUSE! "))
        // The assistant's name drives the default wake phrase.
        assertEquals("hey andy", VoiceSettings.DEFAULT_PHRASE)
        assertTrue(VoskWakeWord.matches("hey muse", "hey muse"))
        assertTrue(VoskWakeWord.matches("[unk] hey muse [unk]", "hey muse"))
        assertFalse(VoskWakeWord.matches("hey", "hey muse"))
        assertFalse(VoskWakeWord.matches("they mused", "hey muse"))
        assertFalse(VoskWakeWord.matches("", "hey muse"))
    }

    // ---- Wake pipeline (VAD gating) with synthetic PCM ----

    private fun silence(amp: Int = 40, seed: Int = 1) = Random(seed).let { r -> ShortArray(FRAME_SAMPLES) { (r.nextInt(2 * amp + 1) - amp).toShort() } }
    private fun voice(amp: Double = 6000.0, hz: Double = 220.0, offset: Int = 0) =
        ShortArray(FRAME_SAMPLES) { i -> (amp * sin(2 * PI * hz * (offset + i) / SAMPLE_RATE)).toInt().toShort() }

    /** Fires when it has seen [needed] consecutive voiced frames: a stand-in for the real recogniser. */
    private class FakeEngine(private val needed: Int) : WakeWordEngine {
        var seen = 0; var accepted = 0; var resets = 0
        override fun accept(frame: ShortArray, length: Int): Boolean { accepted++; seen++; return seen >= needed }
        override fun reset() { seen = 0; resets++ }
        override fun close() = Unit
    }

    @Test fun silenceNeverReachesTheEngine() {
        val engine = FakeEngine(3)
        val p = WakePipeline(engine)
        repeat(500) { assertFalse(p.feed(silence(seed = it))) }
        assertEquals(0, engine.accepted)
        assertEquals(500L, p.totalFrames)
    }

    @Test fun speechWithPreRollTriggersThenSilenceResets() {
        val engine = FakeEngine(8)
        val p = WakePipeline(engine, preRollFrames = 4)
        repeat(20) { p.feed(silence(seed = it)) }
        var hit = false
        for (k in 0 until 6) hit = p.feed(voice(offset = k * FRAME_SAMPLES)) || hit
        // 4 pre-roll frames + 6 voiced = 10 ≥ 8 → the phrase fires within the utterance.
        assertTrue(hit)
        assertTrue(engine.resets >= 1)
    }

    @Test fun vadAdaptsToLoudRoomNoise() {
        val vad = EnergyVad()
        repeat(200) { vad.isVoiced(silence(amp = 600, seed = it)) } // steady fan noise
        var noisyVoiced = 0
        repeat(50) { if (vad.isVoiced(silence(amp = 600, seed = 1000 + it))) noisyVoiced++ }
        assertTrue("room noise should mostly be gated, got $noisyVoiced/50", noisyVoiced < 10)
        assertTrue(vad.isVoiced(voice(amp = 9000.0)))
    }

    @Test fun vadCostIsTinyPerFrame() {
        val p = WakePipeline(FakeEngine(Int.MAX_VALUE))
        val frames = 12_500 // 1000 s of audio at 80 ms frames
        val t0 = System.nanoTime()
        repeat(frames) { p.feed(silence(seed = it % 64)) }
        val ms = (System.nanoTime() - t0) / 1e6
        val perFrameUs = ms * 1000 / frames
        println("VAD gate: %.1f µs per 80 ms frame (%.0f frames/s capacity)".format(perFrameUs, 1e6 / perFrameUs))
        assertTrue("VAD must stay well under 1 ms per frame, was $perFrameUs µs", perFrameUs < 1000)
    }

    // ---- Conversation flow ----

    private class FakeIo(var speaks: Boolean = true) : ConversationIo {
        val log = mutableListOf<String>()
        var t = 0L
        override fun startListening() { log += "listen" }
        override fun stopListening() { log += "stopListen" }
        override fun say(text: String) { log += "say:$text" }
        override fun cancelAll() { log += "cancel" }
        override fun confirm(approved: Boolean) { log += "confirm:$approved" }
        override fun cue() { log += "cue" }
        override fun now() = t
        override fun willSpeak() = speaks
    }

    @Test fun continuousConversationListensForFollowUpThenTimesOut() {
        val io = FakeIo()
        var ended = 0
        val c = Conversation(io, continuous = { true }, onEnded = { ended++ })
        c.onWake()
        assertEquals(listOf("cue", "listen"), io.log)
        c.onPhase(MusePhase.Listening, false)
        c.onPhase(MusePhase.Thinking, false)
        c.onPhase(MusePhase.Idle, false)     // thought done; speech expected → don't grab the mic yet
        assertEquals(listOf("cue", "listen"), io.log)
        c.onPhase(MusePhase.Speaking, false)
        c.onPhase(MusePhase.Idle, false)     // spoke → follow-up window
        assertEquals("listen", io.log.last())
        assertTrue(c.inFollowUp)
        c.onPhase(MusePhase.Listening, false)
        io.t += Conversation.FOLLOW_UP_MS + 1
        c.tick()
        assertEquals("stopListen", io.log.last())
        assertFalse(c.active)
        assertEquals(1, ended)
    }

    @Test fun ttsNoShowStillContinues() {
        val io = FakeIo()
        val c = Conversation(io, continuous = { true }, onEnded = {})
        c.onWake(); c.onPhase(MusePhase.Listening, false); c.onPhase(MusePhase.Thinking, false); c.onPhase(MusePhase.Idle, false)
        io.t += Conversation.SPEECH_START_MS + 1
        c.tick()
        assertEquals("listen", io.log.last())
        assertTrue(c.inFollowUp)
    }

    @Test fun nonContinuousEndsAfterAnswerAndSilenceEndsToo() {
        val io = FakeIo(speaks = false)
        var ended = 0
        val c = Conversation(io, continuous = { false }, onEnded = { ended++ })
        c.onWake(); c.onPhase(MusePhase.Listening, false); c.onPhase(MusePhase.Thinking, false); c.onPhase(MusePhase.Idle, false)
        assertFalse(c.active); assertEquals(1, ended)
        c.onWake(); c.onPhase(MusePhase.Listening, false); c.onPhase(MusePhase.Idle, false) // heard nothing
        assertFalse(c.active); assertEquals(2, ended)
    }

    @Test fun spokenConfirmationAndStop() {
        val io = FakeIo()
        val c = Conversation(io, continuous = { true }, onEnded = {})
        c.onWake(); c.onPhase(MusePhase.Listening, false); c.onPhase(MusePhase.Thinking, false)
        c.onPhase(MusePhase.Thinking, true)                       // agent wants approval
        assertTrue(io.log.last().startsWith("say:Should I go ahead"))
        c.onPhase(MusePhase.Speaking, true); c.onPhase(MusePhase.Idle, true)
        assertEquals("listen", io.log.last())
        c.onPhase(MusePhase.Listening, true)
        assertTrue(c.onTranscript("yes, send it"))
        assertEquals("confirm:true", io.log.last())
        assertFalse(c.onTranscript("what time is it"))           // normal questions go to the AI
        assertTrue(c.onTranscript("stop"))
        assertEquals("cancel", io.log.last())
        assertFalse(c.active)
    }

    @Test fun bargeInRestartsListening() {
        val io = FakeIo()
        val c = Conversation(io, continuous = { true }, onEnded = {})
        c.onWake(); c.onPhase(MusePhase.Listening, false); c.onPhase(MusePhase.Thinking, false); c.onPhase(MusePhase.Speaking, false)
        io.log.clear()
        c.onBargeIn()
        assertEquals(listOf("cue", "listen"), io.log)
        assertTrue(c.active)
    }

    @Test fun yesWithoutPendingConfirmationGoesToTheAi() {
        val io = FakeIo()
        val c = Conversation(io, continuous = { true }, onEnded = {})
        c.onWake()
        assertFalse(c.onTranscript("yes"))
        assertFalse(Conversation(io, { true }, {}).onTranscript("stop")) // inactive conversations never intercept
    }
}
