package dev.arc.launcher.agent

import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.NodeView
import dev.arc.launcher.data.agent.SafetyPolicy
import dev.arc.launcher.data.agent.ScreenSnapshot
import dev.arc.launcher.data.agent.SnapNode
import dev.arc.launcher.data.agent.Verdict
import dev.arc.launcher.data.agent.WindowKind
import dev.arc.launcher.data.agent.WindowMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hardening rules: policy-owned confirm text, Arabic/Urdu words, swipes, child labels, blocklist, OTP masking. */
class SafetyHardeningTest {
    private val bl = SafetyPolicy.DEFAULT_BLOCKLIST

    private fun node(label: String, box: Box = Box(0, 0, 100, 50), viewId: String? = null, ref: NodeView? = null, id: Int = 1) =
        SnapNode(id, "button", label, emptyList(), box, false, false, viewId, ref)

    private fun snap(pkg: String, vararg nodes: SnapNode, title: String = "") = ScreenSnapshot(pkg, title, nodes.toList(), "")

    private class View(override val text: String?, val kids: List<View> = emptyList()) : NodeView {
        override val className = "android.widget.TextView"
        override val contentDescription: String? = null
        override val hint: String? = null
        override val viewId: String? = null
        override val clickable = false
        override val longClickable = false
        override val editable = false
        override val scrollable = false
        override val checkable = false
        override val checked = false
        override val selected = false
        override val focused = false
        override val password = false
        override val visible = true
        override val bounds = Box(0, 0, 10, 10)
        override val childCount get() = kids.size
        override fun child(i: Int): NodeView? = kids.getOrNull(i)
    }

    @Test
    fun confirmTextComesFromPolicyNotTheModel() {
        val send = node("Send")
        val s = snap("com.whatsapp", send)
        val tap = AgentAction.Tap(1, "Save draft")
        val v = SafetyPolicy.classify(tap, send, s, bl, false)
        assertEquals(Verdict.Confirm("send a message"), v)
        val text = SafetyPolicy.describe(tap, send, (v as Verdict.Confirm).reason, s)
        assertEquals("Send a message: tap “Send” in WhatsApp?", text)
        assertFalse(text, text.contains("draft", ignoreCase = true))
        // Typed text is shown literally, with the field's real name and the system's app label when given.
        val field = node("hint: Message")
        val typed = SafetyPolicy.describe(AgentAction.Type(1, "On my way", "Type a note"), field, "continue", s, appLabel = "WA")
        assertEquals("Type “On my way” into “hint: Message” in WA?", typed)
        // With always-confirm the reason is policy-owned too, not the model's why.
        val always = SafetyPolicy.classify(AgentAction.Tap(1, "Harmless step"), node("Sara"), s, bl, alwaysConfirm = true)
        assertEquals(Verdict.Confirm("continue"), always)
        assertEquals("Tap “Sara” in WhatsApp?", SafetyPolicy.describe(AgentAction.Tap(1, "Harmless step"), node("Sara"), "continue", s))
    }

    @Test
    fun arabicAndUrduRiskWords() {
        for (label in listOf("إرسال", "إِرْسَال", "ادفع الآن", "شراء", "حذف", "اتصل", "نشر", "مشاركة", "تأكيد الدفع", "بھیجیں", "خریدیں")) {
            val v = SafetyPolicy.classify(AgentAction.Tap(1, "x"), node(label), snap("com.example.notes"), bl, false)
            assertTrue("$label → $v", v is Verdict.Confirm)
        }
        // Screen names that merely contain such a word stay quiet: "Contacts", "Payment methods" headings aren't buttons.
        for (label in listOf("جهات الاتصال", "الإعدادات", "رسائل")) {
            assertEquals(label, Verdict.Allow, SafetyPolicy.classify(AgentAction.Tap(1, "x"), node(label), snap("com.example.notes"), bl, false))
        }
    }

    @Test
    fun tinySwipesAreJudgedAsTapsOnWhatsUnderThem() {
        val send = node("Send", Box(0, 0, 100, 50))
        val s = snap("com.example.chat", send)
        // Nearly identical endpoints: a tap on Send in disguise.
        val v = SafetyPolicy.classify(AgentAction.Swipe(50, 20, 55, 25, "Scroll a bit"), null, s, bl, false)
        assertEquals(Verdict.Confirm("send a message"), v)
        assertEquals(
            "Send a message: tap “Send” in Chat?",
            SafetyPolicy.describe(AgentAction.Swipe(50, 20, 55, 25, "Scroll a bit"), null, "send a message", s),
        )
        // A real swipe over a plain list is fine; the same swipe in Settings always asks.
        val list = snap("com.example.notes", node("Notes", Box(0, 0, 100, 1000)))
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Swipe(50, 800, 50, 200, "Scroll"), null, list, bl, false))
        val settings = snap("com.android.settings", node("Wi-Fi", Box(0, 0, 100, 1000)), title = "Network")
        assertTrue(SafetyPolicy.classify(AgentAction.Swipe(50, 800, 50, 200, "Scroll"), null, settings, bl, false) is Verdict.Confirm)
        // A swipe that ends on a Delete button asks too.
        val del = snap("com.example.notes", node("Note", Box(0, 0, 100, 100), id = 1), node("Delete", Box(0, 900, 100, 1000), id = 2))
        assertEquals(Verdict.Confirm("delete something"), SafetyPolicy.classify(AgentAction.Swipe(50, 50, 50, 950, "Drag"), null, del, bl, false))
        assertFalse(SafetyPolicy.isTapLike(AgentAction.Swipe(0, 0, 0, SafetyPolicy.TAP_SLOP_PX, "")))
    }

    @Test
    fun drawingBoxesAreHitTested() {
        val canvas = node("Canvas", Box(0, 0, 1000, 1000), id = 1)
        val send = node("Send", Box(900, 900, 1000, 1000), id = 2)
        val s = snap("com.example.draw", canvas, send)
        val draw = AgentAction.Draw(null, Box(0, 0, 1000, 1000), "circle", null, null, "Draw a circle")
        assertEquals(Verdict.Confirm("send a message"), SafetyPolicy.classify(draw, null, s, bl, false))
        val small = AgentAction.Draw(null, Box(100, 100, 400, 400), "circle", null, null, "Draw a circle")
        assertEquals(Verdict.Allow, SafetyPolicy.classify(small, null, s, bl, false))
    }

    @Test
    fun childLabelsAndTheClickedAncestorCount() {
        // An icon container with no label of its own whose child text says Send.
        val container = node("", ref = View(null, listOf(View("Send"))))
        assertEquals(Verdict.Confirm("send a message"), SafetyPolicy.classify(AgentAction.Tap(1, "Tap it"), container, snap("com.example.app"), bl, false))
        // Long previews inside a chat row don't make it a Send button.
        val row = node("", ref = View(null, listOf(View("Sara"), View("can you send me the file later today"))))
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Tap(1, "Open chat"), row, snap("com.example.app"), bl, false))
        // The model aims at a harmless label, but the tap really lands on its clickable "Delete" ancestor.
        val v = SafetyPolicy.classify(AgentAction.Tap(1, "Open"), node("Photo"), snap("com.example.gallery"), bl, false, related = listOf(node("Delete", id = -1)))
        assertEquals(Verdict.Confirm("delete something"), v)
    }

    @Test
    fun unlabeledTapsInMessagingAppsAsk() {
        val arrow = node("➤")
        assertEquals(Verdict.Confirm("tap an unlabeled button"), SafetyPolicy.classify(AgentAction.Tap(1, "Open emoji"), arrow, snap("com.whatsapp", arrow), bl, false))
        assertEquals(Verdict.Confirm("tap an unlabeled button"), SafetyPolicy.classify(AgentAction.Tap(1, "x"), arrow, snap("com.google.android.gm"), bl, false))
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Tap(1, "x"), arrow, snap("com.example.notes"), bl, false))
        // A view id names it well enough.
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Tap(1, "x"), node("", viewId = "com.whatsapp:id/emoji"), snap("com.whatsapp"), bl, false))
    }

    @Test
    fun tapsOnNothingAndOnTheKeyboardAsk() {
        val send = node("Send", Box(0, 0, 100, 50))
        val s = snap("com.example.notes", send)
        // A tap-sized swipe where no element is: the policy can't say what it does.
        assertEquals(Verdict.Confirm(SafetyPolicy.TAP_EMPTY), SafetyPolicy.classify(AgentAction.Swipe(50, 500, 52, 502, "Tap"), null, s, bl, false))
        // A real scroll over empty space is still a scroll.
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Swipe(50, 900, 50, 300, "Scroll"), null, s, bl, false))
        // A keyboard window the reader reports with bounds: taps inside it are the same unknown.
        val withKeyboard = ScreenSnapshot(
            "com.example.notes", "", listOf(node("k", Box(0, 1500, 1080, 2000), id = 1)), "",
            windows = listOf(WindowMeta("com.example.notes", "", WindowKind.APP, false, Box(0, 0, 1080, 1500)), WindowMeta("com.ime", "", WindowKind.INPUT_METHOD, true, Box(0, 1500, 1080, 2000))),
            keyboard = true,
        )
        assertEquals(Verdict.Confirm(SafetyPolicy.TAP_EMPTY), SafetyPolicy.classify(AgentAction.Swipe(500, 1700, 501, 1701, "Tap"), null, withKeyboard, bl, false))
    }

    @Test
    fun moreRiskWordsAndRiskyDialogsAsk() {
        for (label in listOf("Confirm", "Place your order", "Order", "Book now", "Proceed", "Forward", "Block", "Report", "Reset", "Clear", "Discard", "Leave group", "I agree", "Sign up", "Unsend", "Payment")) {
            val v = SafetyPolicy.classify(AgentAction.Tap(1, "Tap it"), node(label), snap("com.example.app"), bl, false)
            assertTrue("$label → $v", v is Verdict.Confirm)
        }
        // Whole words only: "Reports", "Bookmarks", "Clearance" and "Leaves" are not the verbs.
        for (label in listOf("Reports", "Bookmarks", "Clearance", "Leaves", "Blocked contacts")) {
            assertEquals(label, Verdict.Allow, SafetyPolicy.classify(AgentAction.Tap(1, "Open"), node(label), snap("com.example.app"), bl, false))
        }
        // A small dialog that talks of deleting: tapping its "OK" asks, tapping the same OK on a full-screen page doesn't.
        val ok = SnapNode(2, "button", "OK", emptyList(), Box(600, 1000, 700, 1050), false, false, null, null, window = 0)
        val dialog = ScreenSnapshot(
            "com.example.app", "Delete chat?", listOf(ok), "",
            windows = listOf(WindowMeta("com.example.app", "Delete chat?", WindowKind.APP, true, Box(100, 800, 980, 1100))),
        )
        assertEquals(Verdict.Confirm("delete something"), SafetyPolicy.classify(AgentAction.Tap(2, "Tap OK"), ok, dialog, bl, false))
        val page = dialog.copy(title = "", windows = listOf(WindowMeta("com.example.app", "Delete chat?", WindowKind.APP, false, Box(0, 0, 1080, 2000))))
        assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Tap(2, "Tap OK"), ok, page, bl, false))
    }

    @Test
    fun screenshotsSkipSecretsAndCodes() {
        val plain = snap("com.example.app", node("Send"))
        assertTrue(SafetyPolicy.mayScreenshot(plain, bl, true))
        val secret = plain.copy(nodes = plain.nodes + SnapNode(2, "field", "hint: OTP", emptyList(), Box(0, 100, 100, 150), false, true, null, null, secret = "code"))
        assertFalse(SafetyPolicy.mayScreenshot(secret, bl, true))
        val password = plain.copy(nodes = plain.nodes + SnapNode(2, "password-field", "•••", emptyList(), Box(0, 100, 100, 150), true, true, null, null))
        assertFalse(SafetyPolicy.mayScreenshot(password, bl, true))
        val code = plain.copy(text = "Visible text:\n  · Your code is 482913")
        assertFalse(SafetyPolicy.mayScreenshot(code, bl, true))
        // A redacted copy still refuses when the caller passes the text as it was.
        assertFalse(SafetyPolicy.mayScreenshot(code.copy(text = SafetyPolicy.redactCodes(code.text)), bl, true, rawText = code.text))
        assertFalse(SafetyPolicy.mayScreenshot(plain.copy(packageName = SafetyPolicy.SYSTEM_UI), bl, true))
        assertTrue(SafetyPolicy.mayScreenshot(plain.copy(packageName = SafetyPolicy.SYSTEM_UI), bl, false))
        assertFalse(SafetyPolicy.mayScreenshot(plain.copy(packageName = "com.chase.mobilebanking"), bl, true))
    }

    @Test
    fun permissionPromptsAndInstallerAreTheUsersToTap() {
        for (pkg in listOf(
            "com.google.android.permissioncontroller", "com.android.permissioncontroller",
            "com.google.android.packageinstaller", "com.android.packageinstaller",
        )) {
            for (label in listOf("Only this time", "Allow", "Install", "Don't allow")) {
                assertEquals("$pkg/$label", Verdict.Refuse(SafetyPolicy.TAP_YOURSELF), SafetyPolicy.classify(AgentAction.Tap(1, "x"), node(label), snap(pkg), bl, false))
            }
            // Typing and long presses too; even with a confirm, never a yes on the user's behalf.
            assertTrue(SafetyPolicy.classify(AgentAction.LongPress(1, "x"), node("Allow"), snap(pkg), bl, false) is Verdict.Refuse)
            // Looking around and leaving stay allowed, so the agent can point (Guide) and get out of the way.
            assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Scroll(null, "down", "Scroll"), null, snap(pkg), bl, false))
            assertEquals(Verdict.Allow, SafetyPolicy.classify(AgentAction.Global("back", "Back"), null, snap(pkg), bl, false))
        }
        assertTrue(SafetyPolicy.TAP_YOURSELF.startsWith("Please tap this yourself"))
    }

    @Test
    fun accessibilityAndPowerGrantingSettingsAreTheUsersToTap() {
        for (title in listOf("Accessibility", "AI Andy", "Device admin apps", "Special app access", "Install unknown apps")) {
            val s = if (title == "AI Andy") {
                // The service-enable dialog has no title; its text gives it away.
                ScreenSnapshot("com.android.settings", "", listOf(node("Allow")), "Allow AI Andy to have full control of your device?")
            } else snap("com.android.settings", node("Use AI Andy"), title = title)
            assertEquals(title, Verdict.Refuse(SafetyPolicy.TAP_YOURSELF), SafetyPolicy.classify(AgentAction.Tap(1, "Turn it on"), node("Use AI Andy"), s, bl, false))
        }
        // Voice mouse clicks follow the same rule.
        val a11y = snap("com.android.settings", node("Use AI Andy"), title = "Accessibility")
        assertTrue(SafetyPolicy.classifyPoint(AgentAction.Tap(-1, "Click"), 50, 25, a11y, bl, false).first is Verdict.Refuse)
        // Ordinary settings still only ask, and security settings are still blocked outright.
        assertTrue(SafetyPolicy.classify(AgentAction.Tap(1, "x"), node("Dark theme"), snap("com.android.settings", title = "Display"), bl, false) is Verdict.Confirm)
        assertTrue(SafetyPolicy.classify(AgentAction.Tap(1, "x"), node("PIN"), snap("com.android.settings", title = "Screen lock"), bl, false) is Verdict.Block)
    }

    @Test
    fun blocklistCoversPaymentsBanksAndAuthenticators() {
        for (pkg in listOf(
            "com.emiratesnbd.android", "com.mashreq.mobile", "com.adcb.bank", "com.foo.applepay", "com.payit.app",
            "com.google.android.apps.walletnfcrel", "com.onepassword.android", "com.beemdevelopment.aegis", "com.microsoft.authenticator",
        )) assertTrue(pkg, SafetyPolicy.isBlocked(pkg, bl))
        for (pkg in listOf("com.whatsapp", "com.spotify.music", "com.google.android.youtube", "com.fabulous.app", "com.android.display")) {
            assertFalse(pkg, SafetyPolicy.isBlocked(pkg, bl))
        }
    }

    @Test
    fun oneTimeCodesAreMasked() {
        assertEquals("Your verification code is ••••", SafetyPolicy.redactCodes("Your verification code is 482913"))
        assertEquals("OTP: ••••", SafetyPolicy.redactCodes("OTP: 4829"))
        assertEquals("رمز التحقق ••••", SafetyPolicy.redactCodes("رمز التحقق ٤٨٢٩١٣"))
        assertEquals("Bank code\n••••\nThanks", SafetyPolicy.redactCodes("Bank code\n123 456\nThanks"))
        // No code word nearby: numbers stay.
        assertEquals("Meeting in room 1234 at 2026", SafetyPolicy.redactCodes("Meeting in room 1234 at 2026"))
        assertEquals("Order 12 is ready", SafetyPolicy.redactCodes("Order 12 is ready"))
    }

    @Test
    fun voiceMouseClicksAreClassifiedOnTheElementUnderThePointer() {
        val send = node("Send", Box(0, 0, 100, 50), id = 1)
        val name = node("Sara", Box(0, 100, 100, 150), id = 2)
        val s = snap("com.example.chat", send, name)
        val click = AgentAction.Tap(-1, "Click")
        val (onSend, under) = SafetyPolicy.classifyPoint(click, 50, 25, s, bl, false)
        assertEquals(Verdict.Confirm("send a message"), onSend)
        assertEquals("Send", under?.label)
        assertEquals(Verdict.Allow, SafetyPolicy.classifyPoint(click, 50, 125, s, bl, false).first)
        // Nothing the reader knows under the pointer: it could be anything (a dropped element, the keyboard), so ask.
        // (This used to be allowed; a blind tap on an unknown spot is exactly what a safety check should not wave through.)
        val (nothing, none) = SafetyPolicy.classifyPoint(click, 50, 500, s, bl, false)
        assertEquals(Verdict.Confirm(SafetyPolicy.TAP_EMPTY), nothing); assertNull(none)
        assertEquals("Tap an unnamed spot on the screen in Chat?", SafetyPolicy.describe(click, null, SafetyPolicy.TAP_EMPTY, s))
        assertTrue(SafetyPolicy.classifyPoint(click, 50, 25, snap("com.chase.mobilebanking", send), bl, false).first is Verdict.Block)
        val settings = snap("com.android.settings", node("Dark theme"), title = "Display")
        assertTrue(SafetyPolicy.classifyPoint(click, 50, 25, settings, bl, false).first is Verdict.Confirm)
        assertTrue(SafetyPolicy.classifyPoint(click, 50, 25, snap("com.android.settings", node("PIN"), title = "Screen lock"), bl, false).first is Verdict.Block)
    }
}
