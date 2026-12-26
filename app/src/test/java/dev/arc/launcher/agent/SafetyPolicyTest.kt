package dev.arc.launcher.agent

import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.SafetyPolicy
import dev.arc.launcher.data.agent.ScreenSnapshot
import dev.arc.launcher.data.agent.SnapNode
import dev.arc.launcher.data.agent.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyPolicyTest {
    private val bl = SafetyPolicy.DEFAULT_BLOCKLIST
    private fun node(label: String, viewId: String? = null, password: Boolean = false) =
        SnapNode(1, "button", label, emptyList(), Box(0, 0, 10, 10), password, editable = password, viewId = viewId, ref = null)
    private fun snap(pkg: String, title: String = "") = ScreenSnapshot(pkg, title, emptyList(), "")

    @Test
    fun outwardActionsNeedConfirmation() {
        for (label in listOf("Send", "Pay now", "Buy", "Delete", "Remove", "Post", "Share", "Call", "Uninstall")) {
            val v = SafetyPolicy.classify(AgentAction.Tap(1, "Tap it"), node(label), snap("com.whatsapp"), bl, false)
            assertTrue("$label → $v", v is Verdict.Confirm)
        }
        // Icon-only button identified by its view id.
        assertTrue(SafetyPolicy.classify(AgentAction.Tap(1, "tap"), node("", "com.app:id/send_btn"), snap("com.app"), bl, false) is Verdict.Confirm)
        // The model's own stated intent counts too.
        assertTrue(SafetyPolicy.classify(AgentAction.Tap(1, "Send the message"), node("➤"), snap("com.app"), bl, false) is Verdict.Confirm)
    }

    @Test
    fun harmlessActionsAreAllowed() {
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Tap(1, "Open the chat"), node("Sara"), snap("com.whatsapp"), bl, false))
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Scroll(null, "down", "Scroll"), null, snap("com.whatsapp"), bl, false))
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Global("back", "Back"), null, snap("com.mybank"), bl, false))
        // "Sender" and "embankment" must not trip the word rules.
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Tap(1, "Open sender"), node("Sender info"), snap("com.mail"), bl, false))
    }

    @Test
    fun blocklistedAppsAndPasswordsAreBlocked() {
        assertTrue(SafetyPolicy.classify(AgentAction.Tap(1, "x"), node("Accounts"), snap("com.chase.mobilebanking"), bl, false) is Verdict.Block)
        assertTrue(SafetyPolicy.classify(AgentAction.Tap(1, "x"), node("Vault"), snap("com.x8bit.bitwarden"), bl, false) is Verdict.Block)
        assertTrue(SafetyPolicy.classify(AgentAction.OpenApp("PayPal", "open"), null, snap("com.app"), bl, false, launchPackage = "com.paypal.android.p2pmobile") is Verdict.Block)
        assertTrue(SafetyPolicy.classify(AgentAction.Type(1, "secret", "type"), node("•••", password = true), snap("com.app"), bl, false) is Verdict.Block)
        assertTrue(SafetyPolicy.classify(AgentAction.Tap(1, "x"), node("Screen lock"), snap("com.android.settings", "Security"), bl, false) is Verdict.Block)
        assertTrue(SafetyPolicy.isBlocked("com.example.cryptowallet", bl))
        assertTrue(!SafetyPolicy.isBlocked("com.example.embankment", setOf("*bank")))
    }

    @Test
    fun alwaysConfirmAsksForEverything() {
        assertTrue(SafetyPolicy.classify(AgentAction.Tap(1, "Open the chat"), node("Sara"), snap("com.whatsapp"), bl, alwaysConfirm = true) is Verdict.Confirm)
        assertTrue(SafetyPolicy.classify(AgentAction.OpenApp("Maps", "open"), null, snap("x"), bl, alwaysConfirm = true, launchPackage = "com.google.android.apps.maps") is Verdict.Confirm)
    }

    @Test
    fun settingsChangesNeedConfirmation() {
        assertTrue(SafetyPolicy.classify(AgentAction.Tap(1, "Turn on dark theme"), node("Dark theme"), snap("com.android.settings", "Display"), bl, false) is Verdict.Confirm)
    }
}
