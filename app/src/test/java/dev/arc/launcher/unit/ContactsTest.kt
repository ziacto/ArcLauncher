package dev.arc.launcher.unit

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import dev.arc.launcher.ArcMode
import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.InstantCommands
import dev.arc.launcher.data.agent.LauncherCommands
import dev.arc.launcher.data.agent.ScreenContext
import dev.arc.launcher.data.agent.ScreenSnapshot
import dev.arc.launcher.data.agent.SnapNode
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.ConsentKind
import dev.arc.launcher.data.ai.LauncherTools
import dev.arc.launcher.data.ai.ToolDeps
import dev.arc.launcher.data.contacts.CallPlanner
import dev.arc.launcher.data.contacts.CallRoute
import dev.arc.launcher.data.contacts.Contact
import dev.arc.launcher.data.contacts.ContactOrder
import dev.arc.launcher.data.contacts.ContactPrefs
import dev.arc.launcher.data.contacts.ContactResolver
import dev.arc.launcher.data.contacts.ContactsRepository
import dev.arc.launcher.data.contacts.NumberOrder
import dev.arc.launcher.data.contacts.PhoneNumber
import dev.arc.launcher.data.contacts.VoiceCall
import dev.arc.launcher.data.guard.PrivacyReport
import dev.arc.launcher.ui.contacts.ContactCalls
import dev.arc.launcher.ui.contacts.NumberPurpose
import dev.arc.launcher.ui.freshViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** Contacts on the arc: order, rail letters, numbers, call vs dial, permission states, voice "call X", and privacy. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ContactsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun c(id: Long, name: String, starred: Boolean = false, photo: String? = null) = Contact(id, "lk$id", name, starred, photo)

    private val people = listOf(
        c(1, "zoë Adams"), c(2, "Ahmed Ali"), c(3, "Mum", starred = true), c(4, "Ángel Ruiz"), c(5, "Bilal", starred = true),
        c(6, "Zia Khan"), c(7, "+971 50 000"), c(8, "Ziad Omar"),
    )

    @Before fun clean() {
        app.getSharedPreferences(ContactPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
    }

    // ------------------------------------------------------------------------------------ order and rail

    @Test fun starredFirstThenAToZIgnoringAccentsAndCase() {
        val sorted = ContactOrder.sort(people).map { it.name }
        assertEquals(listOf("Bilal", "Mum", "+971 50 000", "Ahmed Ali", "Ángel Ruiz", "Zia Khan", "Ziad Omar", "zoë Adams"), sorted)
    }

    @Test fun railLettersAndJumpsSkipTheStarredGroup() {
        val sorted = ContactOrder.sort(people + c(9, "Bob"))
        assertEquals(setOf('#', 'A', 'B', 'M', 'Z'), ContactOrder.letters(sorted))
        // 'B' has a starred Bilal at the top and a plain Bob in the A–Z part: the rail goes to Bob.
        assertEquals("Bob", sorted[ContactOrder.indexOfLetter(sorted, 'B')].name)
        // A letter only starred contacts have ('M' = Mum) still jumps to that one.
        assertEquals("Mum", sorted[ContactOrder.indexOfLetter(sorted, 'M')].name)
        assertEquals("Zia Khan", sorted[ContactOrder.indexOfLetter(sorted, 'Z')].name)
        assertEquals(-1, ContactOrder.indexOfLetter(sorted, 'Q'))
        assertEquals("#", c(10, "  ").initial)
        assertEquals("Á", c(11, "ángel").initial)
    }

    @Test fun contactsModeShowsContactsNotApps() {
        val vm = freshViewModel()
        vm.contacts.publishForTest(people)
        vm.setMode(ArcMode.Contacts)
        assertEquals("Bilal", vm.contacts.contacts.value.first().name)
        assertTrue(vm.contacts.granted.value)
        assertTrue(vm.arcApps.value.isEmpty())
        vm.reset()
        assertEquals(ArcMode.Favorites, vm.mode.value)
    }

    // ------------------------------------------------------------------------------------ permission states

    @Test fun permissionDeniedMeansNoContactsAndNoReads() {
        val repo = ContactsRepository(app, CoroutineScope(Dispatchers.Unconfined))
        repo.refreshAccess()
        assertFalse(repo.granted.value)
        assertTrue(repo.contacts.value.isEmpty())
        assertFalse(repo.loaded.value)
        repo.publishForTest(people, granted = false)
        assertTrue("denied: nothing is kept", repo.contacts.value.isEmpty())
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        val live = ContactsRepository(app, CoroutineScope(Dispatchers.Unconfined))
        live.refreshAccess()
        assertTrue(live.granted.value)
        live.close()
    }

    @Test fun privacyDashboardListsContactsAndPhone() {
        val perms = PrivacyReport.permissions(app)
        val contacts = perms.single { it.id == "contacts" }
        val phone = perms.single { it.id == "phone" }
        assertFalse(contacts.granted)
        assertFalse(phone.granted)
        assertTrue(contacts.purpose.contains("never sent", ignoreCase = true))
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, PrivacyReport.permissionIntent(app, "contacts").action)
        assertFalse(ConsentKind.CONTACTS.remembered)
        assertFalse(ConsentKind.CALL_PHONE.remembered)
    }

    // ------------------------------------------------------------------------------------ numbers

    @Test fun numbersFoldDuplicatesDefaultFirstThenLastUsed() {
        val raw = listOf(
            PhoneNumber("+971 50 111 2222", "Mobile"),
            PhoneNumber("04 333 4444", "Work"),
            PhoneNumber("+971501112222", "Mobile", primary = true),
            PhoneNumber("055 999", "Home"),
        )
        val sorted = NumberOrder.sort(raw, lastUsed = "055-999")
        assertEquals(listOf("+971501112222", "055 999", "04 333 4444"), sorted.map { it.number })
        assertTrue(sorted[0].primary)
        assertEquals("+971501112222", NumberOrder.pick(sorted, null)?.number)
        val noDefault = NumberOrder.sort(raw.filterNot { it.primary }, lastUsed = "04 333 4444")
        assertEquals("04 333 4444", noDefault.first().number)
        assertEquals("04 333 4444", NumberOrder.pick(noDefault, "04 333 4444")?.number)
        assertNull("several numbers, no default, none used yet: ask", NumberOrder.pick(NumberOrder.sort(raw.filterNot { it.primary }, null), null))
    }

    // ------------------------------------------------------------------------------------ call vs dial

    @Test fun routeDialsByDefaultAndCallsOnlyWhenOptedInAndAllowed() {
        assertEquals(CallRoute.DIAL, CallPlanner.route(direct = false, canCall = false))
        assertEquals("permission alone never calls", CallRoute.DIAL, CallPlanner.route(direct = false, canCall = true))
        assertEquals("opted in but not allowed: dial", CallRoute.DIAL, CallPlanner.route(direct = true, canCall = false))
        assertEquals(CallRoute.CALL, CallPlanner.route(direct = true, canCall = true))
    }

    @Test fun intentsNeedNoPermissionExceptTheCall() {
        assertEquals(Intent.ACTION_CALL, CallPlanner.callIntent("+971 50 111").action)
        assertEquals("tel:%2B97150111", CallPlanner.callIntent("+971 50 111").dataString)
        assertEquals(Intent.ACTION_DIAL, CallPlanner.dialIntent("050 111").action)
        assertEquals(Intent.ACTION_SENDTO, CallPlanner.messageIntent("050 111").action)
        assertTrue(CallPlanner.messageIntent("050 111").dataString!!.startsWith("smsto:"))
        assertEquals("https://wa.me/971501112222", CallPlanner.whatsAppIntent("+971 50 111 2222", "com.whatsapp").dataString)
        assertEquals("com.whatsapp", CallPlanner.whatsAppIntent("00971501112222", "com.whatsapp").`package`)
        assertEquals("971501112222", CallPlanner.waDigits("00971501112222"))
    }

    private fun calls(repo: ContactsRepository) = ContactCalls(app, repo) { block -> runBlocking { block() } }

    private fun nextStarted(): Intent? = Shadows.shadowOf(app).nextStartedActivity

    @Test fun tapDialsByDefaultEvenWithPermissionAndCallsOnlyWhenOptedIn() {
        val repo = ContactsRepository(app, CoroutineScope(Dispatchers.Unconfined))
        val zia = c(6, "Zia Khan")
        val calls = calls(repo)
        assertFalse("direct calling is off by default", repo.prefs.callDirect)
        // Default: the dialer with the number, with or without CALL_PHONE.
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.CALL_PHONE)
        calls.call(zia, "+971 50 111")
        assertEquals(Intent.ACTION_DIAL, nextStarted()?.action)
        assertEquals("+971 50 111", repo.prefs.lastNumber(zia))
        // Opted in and allowed: ACTION_CALL.
        repo.prefs.callDirect = true
        calls.call(zia, "+971 50 111")
        assertEquals(Intent.ACTION_CALL, nextStarted()?.action)
        // Opted in but the permission was revoked: back to the dialer, no prompt from a tap.
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.CALL_PHONE)
        calls.call(zia, "+971 50 111")
        assertEquals(Intent.ACTION_DIAL, nextStarted()?.action)
        repo.prefs.callDirect = false
    }

    @Test fun severalNumbersOpenTheChooserAndRememberThePick() {
        val repo = ContactsRepository(app, CoroutineScope(Dispatchers.Unconfined))
        val zia = c(6, "Zia Khan")
        val one = c(2, "Ahmed Ali")
        repo.numbersForTest = { if (it.id == 6L) listOf(PhoneNumber("050 1", "Mobile"), PhoneNumber("04 2", "Work")) else listOf(PhoneNumber("050 9", "Mobile")) }
        val calls = calls(repo)
        calls.tap(one)
        assertEquals("one number: no chooser", Intent.ACTION_DIAL, nextStarted()?.action)
        calls.tap(zia)
        assertNull(nextStarted())
        val choose = calls.choosing!!
        assertEquals(2, choose.numbers.size)
        assertEquals(NumberPurpose.CALL, choose.purpose)
        calls.picked(choose, PhoneNumber("04 2", "Work"))
        assertEquals("tel:042", nextStarted()?.dataString)
        assertEquals("04 2", repo.prefs.lastNumber(zia))
        // Next time the last used number comes right after the default (none here: first).
        val again = runBlocking { repo.numbers(zia) }
        assertEquals("04 2", again.first().number)
        assertNull(calls.choosing)
    }

    // ------------------------------------------------------------------------------------ voice "call X"

    @Test fun callCommandParsesNamesInAnyScriptAndRejectsNonCalls() {
        assertEquals("zia", InstantCommands.callName("Call Zia"))
        assertEquals("sara khan", InstantCommands.callName("phone Sara Khan please"))
        assertEquals("mom", InstantCommands.callName("Hey Andy, call my mom"))
        assertEquals("zia", InstantCommands.callName("give Zia a call"))
        assertEquals("bilal", InstantCommands.callName("ring Bilal"))
        assertEquals("زياد", InstantCommands.callName("call زياد"))
        assertNull(InstantCommands.callName("call me Bob"))
        assertNull(InstantCommands.callName("call 911"))
        assertNull(InstantCommands.callName("call the police"))
        assertNull(InstantCommands.callName("call an ambulance"))
        assertNull(InstantCommands.callName("call Zia and tell him I'm late"))
        assertNull(InstantCommands.callName("open WhatsApp"))
        assertNull(InstantCommands.callName("give me a call"))
        // The existing instant commands are unchanged.
        assertNull(InstantCommands.parse("call Zia"))
        assertEquals(AgentAction.OpenApp("whatsapp", "Open whatsapp"), InstantCommands.parse("Open WhatsApp"))
    }

    @Test fun resolverPrefersWholeNamesThenStarredAndReportsTies() {
        val list = people + c(20, "Zia Ahmed")
        assertEquals(ContactResolver.Match.One(c(6, "Zia Khan")), ContactResolver.resolve("zia khan", list))
        assertTrue(ContactResolver.resolve("zia", list) is ContactResolver.Match.Many)
        val starredZia = list.map { if (it.id == 20L) it.copy(starred = true) else it }
        assertEquals(20L, (ContactResolver.resolve("zia", starredZia) as ContactResolver.Match.One).contact.id)
        assertEquals("Mum", (ContactResolver.resolve("mum", list) as ContactResolver.Match.One).contact.name)
        assertEquals("Ángel Ruiz", (ContactResolver.resolve("angel", list) as ContactResolver.Match.One).contact.name)
        assertEquals(ContactResolver.Match.None, ContactResolver.resolve("Quentin", list))
    }

    @Test fun voiceCallUsesTheSameCallOrDialFallback() {
        val numbers = mapOf(6L to listOf(PhoneNumber("050 1", "Mobile"), PhoneNumber("04 2", "Work", primary = true)))
        fun plan(name: String, canCall: Boolean, last: String? = null) =
            VoiceCall.plan(name, people, { NumberOrder.sort(numbers[it.id].orEmpty(), last) }, { last }, canCall)
        val call = plan("zia khan", canCall = true)
        assertEquals(Intent.ACTION_CALL, call.intent?.action)
        assertEquals("tel:042", call.intent?.dataString)
        assertEquals(Intent.ACTION_DIAL, plan("zia khan", canCall = false).intent?.action)
        assertNull(plan("Quentin", canCall = true).intent)
        assertTrue(plan("Mum", canCall = true).line.contains("no phone number"))
        val runner = runBlocking { VoiceCall.run(app, "zia") }
        assertTrue("no contacts permission: asks for it, reads nothing", runner.contains("allow contacts"))
    }

    // ------------------------------------------------------------------------------------ privacy

    @Test fun nothingContactRelatedReachesTheAi() {
        // 1. The model's view of AI Andy's own screen is a fixed line, whatever the contacts arc shows.
        val node = SnapNode(1, "button", "Zia Khan", emptyList(), Box(0, 0, 10, 10), password = false, editable = false, viewId = null, ref = null)
        val own = ScreenSnapshot("dev.arc.launcher", "", listOf(node), "Zia Khan +971501112222")
        val described = ScreenContext.describe(own, emptySet())
        assertFalse(described.contains("Zia"))
        assertFalse(described.contains("971"))
        // 2. In Contacts mode the arc_* tools' list of home-screen apps holds no contact.
        val vm = freshViewModel()
        vm.contacts.publishForTest(people)
        vm.setMode(ArcMode.Contacts)
        assertTrue(LauncherCommands.sink!!.homeScreenApps().none { it.contains("Zia") })
        // 3. No AI tool reads contacts: the only contact tool opens the system "new contact" screen.
        val tools = LauncherTools(ToolDeps(app, { emptyList() }, {}, { true }, { true }, { emptyList() }, { emptyList() }, AiSettings(app)))
        val contactTools = tools.specs.filter { "contact" in it.name || "contact" in it.description.lowercase() }.map { it.name }
        assertTrue(contactTools.toString(), contactTools.all { it == "add_contact" || it == "start_message" })
        assertTrue(tools.specs.none { s -> people.any { p -> s.description.contains(p.name) } })
        // 4. "call Zia" is answered on the device: Muse routes it before any model call (see Muse.onTranscript).
        assertNotNull(InstantCommands.callName("call Zia"))
    }
}
