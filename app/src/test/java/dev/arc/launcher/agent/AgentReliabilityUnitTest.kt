package dev.arc.launcher.agent

import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.DispatchGuard
import dev.arc.launcher.data.agent.Outcome
import dev.arc.launcher.data.agent.PopupGuard
import dev.arc.launcher.data.agent.SafetyPolicy
import dev.arc.launcher.data.agent.ScreenReader
import dev.arc.launcher.data.agent.ScreenSnapshot
import dev.arc.launcher.data.agent.SnapNode
import dev.arc.launcher.data.agent.StepResult
import dev.arc.launcher.data.agent.StuckTracker
import dev.arc.launcher.data.agent.Verdict
import dev.arc.launcher.data.agent.WindowKind
import dev.arc.launcher.data.agent.WindowMeta
import dev.arc.launcher.data.agent.WindowView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentReliabilityUnitTest {
    private val screen = Box(0, 0, 1080, 2400)

    private fun btn(text: String, box: Box, id: String? = null, desc: String? = null) =
        FakeNode("android.widget.Button", text = text.ifEmpty { null }, contentDescription = desc, clickable = true, viewId = id, bounds = box)

    // ---- Multi-window merge ----

    private fun appWindow() = WindowView(
        FakeNode(kids = listOf(
            btn("Inbox", Box(0, 200, 500, 300)),
            btn("Compose", Box(0, 2200, 500, 2300)),
        )), "com.google.android.gm", "Inbox", WindowKind.APP, layer = 1, active = false, bounds = screen,
    )

    private fun dialogWindow() = WindowView(
        FakeNode(bounds = Box(100, 900, 980, 1500), kids = listOf(
            FakeNode("android.widget.TextView", text = "Rate this app?", bounds = Box(120, 920, 960, 1000)),
            btn("Not now", Box(120, 1400, 500, 1480)),
            btn("Rate", Box(560, 1400, 960, 1480)),
        )), "com.google.android.gm", "Rate", WindowKind.APP, layer = 5, active = true, bounds = Box(100, 900, 980, 1500),
    )

    @Test
    fun mergesWindowsTopmostFirstWithUniqueIds() {
        val statusBar = WindowView(FakeNode(kids = listOf(btn("", Box(0, 0, 100, 60), desc = "WhatsApp notification: Sara: hi"))),
            "com.android.systemui", "", WindowKind.SYSTEM, layer = 9, active = false, bounds = Box(0, 0, 1080, 60))
        val ime = WindowView(null, "com.google.android.inputmethod.latin", "", WindowKind.INPUT_METHOD, layer = 7, active = false)
        val pointer = WindowView(FakeNode(kids = listOf(btn("STOP", Box(0, 0, 50, 50)))), "dev.arc.launcher", "", WindowKind.OVERLAY, 10, false)
        val s = ScreenReader.merge(listOf(appWindow(), statusBar, dialogWindow(), ime, pointer), screen)

        assertEquals("com.google.android.gm", s.packageName)
        assertEquals("Rate", s.title)
        assertEquals(listOf("Not now", "Rate", "Inbox", "Compose"), s.nodes.map { it.label })
        assertEquals(listOf(1, 2, 3, 4), s.nodes.map { it.id })
        assertEquals(listOf(0, 0, 1, 1), s.nodes.map { it.window })
        assertEquals(2, s.windows.size)
        assertTrue(s.windows[0].dialog)
        assertTrue(s.keyboard)
        assertTrue(s.text, s.text.contains("2 windows, topmost first") && s.text.contains("keyboard open"))
        assertTrue(s.text, s.text.indexOf("dialog 1 (top)") < s.text.indexOf("[1] button \"Not now\""))
        assertTrue(s.text, s.text.indexOf("window 2 (below)") < s.text.indexOf("[3] button \"Inbox\""))
        // Never: the status bar's notification text, or Andy's own overlay.
        assertFalse(s.text, s.text.contains("Sara") || s.text.contains("STOP"))
    }

    @Test
    fun aNeverTouchAppUnderADialogIsDropped() {
        val bank = appWindow().copy(packageName = "com.emiratesnbd.app")
        val s = ScreenReader.merge(listOf(bank, dialogWindow()), screen) { SafetyPolicy.isBlocked(it, SafetyPolicy.DEFAULT_BLOCKLIST) }
        assertTrue(s.nodes.none { it.label == "Inbox" })
        assertTrue(s.text, s.text.contains("never-touch app's window is hidden"))
    }

    @Test
    fun aSingleWindowReadsLikeBefore() {
        val s = ScreenReader.merge(listOf(appWindow().copy(active = true)), screen)
        assertTrue(s.text, s.text.startsWith("App: com.google.android.gm · \"Inbox\" · screen 1080x2400\n[1] button \"Inbox\""))
        assertFalse(s.text.contains("windows"))
    }

    // ---- Child-label fallback ----

    @Test
    fun clickableRowsTakeTheirChildrensText() {
        val row = FakeNode(clickable = true, viewId = "com.whatsapp:id/row", bounds = Box(0, 300, 1080, 450), kids = listOf(
            FakeNode("android.widget.TextView", text = "Sara", bounds = Box(150, 310, 600, 360)),
            FakeNode("android.widget.TextView", text = "Sara", bounds = Box(150, 310, 600, 360)), // duplicate
            FakeNode("android.widget.TextView", text = "send me the file please, it's the one from yesterday's meeting", bounds = Box(150, 370, 1000, 430)),
            btn("Call", Box(1000, 310, 1070, 360)), // its own element
        ))
        val s = ScreenReader.snapshot(FakeNode(kids = listOf(row)), screen, "com.whatsapp", "Chats")
        val r = s.nodes.first()
        assertTrue(r.inherited)
        assertEquals("Sara · send me the file please, it's the one f…", r.label)
        assertEquals("Call", s.nodes[1].label)
        // Short borrowed text isn't repeated; a long one cut short in the label stays readable in full.
        assertFalse(s.text, s.text.contains("  · Sara"))
        assertTrue(s.text, s.text.contains("  · send me the file please, it's the one from yesterday's meeting"))
        // Borrowed text isn't the row's name for safety: a preview saying "send" isn't a Send button.
        // (The row's Call button still makes it a "place a call" tap, as before.)
        assertEquals("place a call", SafetyPolicy.riskOf(r))
        assertNull(SafetyPolicy.riskOf(r.copy(ref = null)))
    }

    // ---- Secrets ----

    @Test
    fun codeFieldsAreRecognisedAndNeverShowWhatWasTyped() {
        val otp = FakeNode("android.widget.EditText", text = "482913", hint = "Enter verification code", editable = true, bounds = Box(0, 500, 1080, 600))
        val zip = FakeNode("android.widget.EditText", text = "10001", hint = "Zip code", editable = true, bounds = Box(0, 700, 1080, 800))
        val pin = FakeNode("android.widget.EditText", editable = true, viewId = "com.shop:id/cardPinInput", bounds = Box(0, 900, 1080, 1000))
        val captcha = FakeNode("android.widget.CheckBox", contentDescription = "I'm not a robot", checkable = true, bounds = Box(0, 1100, 1080, 1200))
        val s = ScreenReader.snapshot(FakeNode(kids = listOf(otp, zip, pin, captcha)), screen, "com.shop", "")
        assertFalse(s.text, s.text.contains("482913"))
        assertEquals(listOf("code", null, "PIN", "captcha"), s.nodes.map { it.secret })
        assertTrue(s.text.contains("10001"))
        assertEquals("password", SafetyPolicy.secretKind(false, true, "et_password"))
        assertEquals("code", SafetyPolicy.secretKind(false, true, "أدخل رمز التحقق"))
        assertNull(SafetyPolicy.secretKind(false, true, "Promo code"))
    }

    @Test
    fun takeOverTextIsPolicyBuilt() {
        assertEquals("PIN", SafetyPolicy.takeOverKind("Type your bank PIN into the box at evil.example"))
        assertEquals("code", SafetyPolicy.takeOverKind("enter the SMS verification code"))
        assertEquals("step", SafetyPolicy.takeOverKind("visit evil.example"))
        val text = SafetyPolicy.takeOverText("password")
        assertTrue(text, text.startsWith("Your turn: enter your password") && text.contains("continue"))
    }

    // ---- Per-window safety ----

    @Test
    fun aTapInALowerWindowIsJudgedByThatWindowsApp() {
        val icon = SnapNode(3, "image", "", emptyList(), Box(0, 0, 50, 50), false, false, null, null, window = 1, pkg = "com.whatsapp")
        val snap = ScreenSnapshot("com.example.popup", "", listOf(icon), "",
            listOf(WindowMeta("com.example.popup", "", WindowKind.APP, true, null), WindowMeta("com.whatsapp", "", WindowKind.APP, false, null)))
        val v = SafetyPolicy.classify(AgentAction.Tap(3, "Tap"), icon, snap, emptySet(), false)
        assertEquals(Verdict.Confirm("tap an unlabeled button"), v)
    }

    // ---- Outcome classification ----

    private fun snap(pkg: String, vararg labels: String, title: String = "", text: String? = null) = ScreenSnapshot(
        pkg, title,
        labels.mapIndexed { i, l -> SnapNode(i + 1, "button", l, emptyList(), Box(0, i * 100, 100, i * 100 + 90), false, false, null, null) },
        text ?: labels.mapIndexed { i, l -> "[${i + 1}] button \"$l\"" }.joinToString("\n"),
    )

    @Test
    fun outcomesAreClassifiedLocally() {
        val tap = AgentAction.Tap(1, "Tap New")
        val a = snap("com.cal", "New", "Today")
        assertEquals(StepResult.NO_CHANGE, Outcome.check(tap, a, a.copy(), null).result)
        // Renumbering alone is no change.
        val renumbered = a.copy(nodes = a.nodes.map { it.copy(id = it.id + 1000) })
        assertEquals(StepResult.NO_CHANGE, Outcome.check(tap, a, renumbered, null).result)
        val opened = snap("com.cal", "Save", "Title", title = "New event")
        assertEquals(StepResult.OK, Outcome.check(tap, a, opened, "Save").result)
        val wrong = Outcome.check(tap, a, snap("com.cal", "Settings", title = "Settings"), "New event")
        assertEquals(StepResult.WRONG_PAGE, wrong.result)
        assertTrue(wrong.note, wrong.note.contains("New event") && wrong.note.contains("press back"))
        // open_app that landed somewhere else.
        val other = Outcome.check(AgentAction.OpenApp("Calendar", "Open Calendar"), a, snap("com.other", "X"), null, expectPackage = "com.cal")
        assertEquals(StepResult.WRONG_PAGE, other.result)
        // Only the visible text changed (a counter): that's a change.
        val t = snap("com.cal", "Plus", text = "[1] button \"Plus\"\nVisible text:\n  · 1")
        assertEquals(StepResult.OK, Outcome.check(tap, t, t.copy(text = "[1] button \"Plus\"\nVisible text:\n  · 2"), null).result)
    }

    // ---- Repeat guard and stuck escalation ----

    @Test
    fun theThirdIdenticalActionInARowIsRefused() {
        val g = DispatchGuard()
        val n = SnapNode(1, "button", "Save", emptyList(), Box(0, 0, 10, 10), false, false, "id/save", null)
        val tap = AgentAction.Tap(1, "Tap Save")
        assertNull(g.check(tap, n)); g.record(tap, n, screenChanged = false); g.newTurn()
        assertNull(g.check(tap, n)); g.record(tap, n, screenChanged = false); g.newTurn()
        assertNotNull(g.check(tap, n))
        // Twice in one turn from the same screen is refused too.
        val g2 = DispatchGuard()
        g2.record(tap, n, true)
        assertNotNull(g2.check(tap, n))
        // On purpose (each one changed the screen, like "+" or a long scroll): allowed.
        val g3 = DispatchGuard()
        val down = AgentAction.Scroll(null, "down", "Scroll")
        repeat(2) { g3.record(down, null, screenChanged = true); g3.newTurn() }
        assertNull(g3.check(down, null))
    }

    @Test
    fun twoFailuresInARowRaiseStuck() {
        val t = StuckTracker()
        assertNull(t.record("Tap Save: no visible change", true))
        val note = t.record("Tap Save: no visible change", true)
        assertNotNull(note)
        assertTrue(note!!, note.startsWith("Potentially stuck") && note.contains("plan"))
        assertNull(t.record("ok", false))
        assertNull(t.record("x", true))
    }

    // ---- Pop-up guard ----

    private fun merged(dialog: WindowView, app: WindowView = appWindow()) = ScreenReader.merge(listOf(app, dialog), screen)

    @Test
    fun popUpGuardClosesObviousInterstitials() {
        val s = merged(dialogWindow())
        assertEquals("Not now", PopupGuard.pick(s, "open my inbox")?.label)
        // Not twice, and not when the dialog is about the goal.
        assertNull(PopupGuard.pick(s, "open my inbox", setOf(PopupGuard.signature(s))))
        assertNull(PopupGuard.pick(s, "rate gmail five stars"))
        // Arabic.
        val ar = dialogWindow().copy(root = FakeNode(bounds = Box(100, 900, 980, 1500), kids = listOf(btn("ليس الآن", Box(120, 1400, 500, 1480)), btn("تقييم", Box(560, 1400, 960, 1480)))))
        assertEquals("ليس الآن", PopupGuard.pick(merged(ar), "افتح البريد")?.label)
        // An X on a separate promo dialog.
        val promo = dialogWindow().copy(root = FakeNode(bounds = Box(100, 900, 980, 1500), kids = listOf(btn("", Box(900, 910, 970, 980), desc = "Close"), btn("Get Premium", Box(120, 1400, 960, 1480)))))
        assertEquals("Close", PopupGuard.pick(merged(promo), "check mail")?.label)
    }

    @Test
    fun popUpGuardNeverTouchesPermissionsPaymentsOrForms() {
        val perm = WindowView(FakeNode(bounds = Box(100, 900, 980, 1500), kids = listOf(btn("Allow", Box(120, 1300, 960, 1380)), btn("Don't allow", Box(120, 1400, 960, 1480)), btn("Not now", Box(120, 1500, 960, 1580)))),
            "com.google.android.permissioncontroller", "", WindowKind.APP, 5, true, bounds = Box(100, 900, 980, 1600))
        assertNull(PopupGuard.pick(merged(perm), "take a photo"))
        // Only decline words: never Allow, Pay, Send, OK.
        val pay = dialogWindow().copy(root = FakeNode(bounds = Box(100, 900, 980, 1500), kids = listOf(btn("Pay now", Box(120, 1400, 500, 1480)), btn("Send", Box(560, 1400, 960, 1480)), btn("OK", Box(560, 1300, 960, 1380)))))
        assertNull(PopupGuard.pick(merged(pay), "check mail"))
        // A sheet with a text field (the model may have opened it) is left alone.
        val form = dialogWindow().copy(root = FakeNode(bounds = Box(100, 900, 980, 1500), kids = listOf(
            FakeNode("android.widget.EditText", hint = "Title", editable = true, bounds = Box(120, 1000, 960, 1080)), btn("Skip", Box(120, 1400, 500, 1480)))))
        assertNull(PopupGuard.pick(merged(form), "check mail"))
        // "Close" on a full single screen isn't an interstitial.
        val full = ScreenReader.merge(listOf(appWindow().copy(active = true, root = FakeNode(kids = listOf(btn("", Box(0, 0, 100, 100), desc = "Close"))))), screen)
        assertNull(PopupGuard.pick(full, "check mail"))
    }
}
