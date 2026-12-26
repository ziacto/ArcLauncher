package dev.arc.launcher.ui

import android.app.Application
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.robolectric.Shadows
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsDisplayed
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.ArcMode
import dev.arc.launcher.data.ai.ConsentKind
import dev.arc.launcher.data.contacts.Contact
import dev.arc.launcher.data.contacts.ContactPhotos
import dev.arc.launcher.data.contacts.PhoneNumber
import dev.arc.launcher.ui.consent.ArcSheet
import dev.arc.launcher.ui.consent.ConsentContent
import dev.arc.launcher.ui.contacts.ContactMenu
import dev.arc.launcher.ui.contacts.ContactMenuContent
import dev.arc.launcher.ui.contacts.NumberChooserContent
import dev.arc.launcher.ui.contacts.NumberPurpose
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Contacts on the arc: the arc itself (photos and initials), the permission card, the long-press menu and the sheets. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class ContactsArcTest {
    @get:Rule val compose = createComposeRule()
    private val shots = File("src/test/screenshots/contacts").apply { mkdirs() }
    private val record = RoborazziOptions(taskType = RoborazziTaskType.Record)

    /** A soft two-tone "portrait": a gradient with a head-and-shoulders silhouette. */
    private fun portrait(top: Int, bottom: Int): Bitmap {
        val n = 160
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawRect(0f, 0f, n.toFloat(), n.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, n.toFloat(), n.toFloat(), top, bottom, Shader.TileMode.CLAMP) })
        val skin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE9C4A6.toInt() }
        cv.drawCircle(n / 2f, n * .42f, n * .2f, skin)
        cv.drawOval(n * .18f, n * .7f, n * .82f, n * 1.25f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2E3A59.toInt() })
        return b
    }

    private val people = listOf(
        Contact(1, "a", "Mum", starred = true, photoUri = "content://test/1"),
        Contact(2, "b", "Zia Khan", starred = true),
        Contact(3, "c", "Aisha Rahman", starred = false, photoUri = "content://test/3"),
        Contact(4, "d", "Ahmed Ali", starred = false),
        Contact(5, "e", "Bilal Siddiqui", starred = false),
        Contact(6, "f", "Carlos Méndez", starred = false, photoUri = "content://test/6"),
        Contact(7, "g", "Dana Whitfield", starred = false),
        Contact(8, "h", "Elena Petrova", starred = false),
        Contact(9, "i", "Farah Haddad", starred = false, photoUri = "content://test/9"),
        Contact(10, "j", "George Okafor", starred = false),
        Contact(11, "k", "Hana Sato", starred = false),
        Contact(12, "l", "Omar Farouk", starred = false),
    )

    private fun fakePhotos() {
        ContactPhotos.putForTest(people[0], portrait(0xFFFFB199.toInt(), 0xFFFF0844.toInt()))
        ContactPhotos.putForTest(people[2], portrait(0xFF84FAB0.toInt(), 0xFF8FD3F4.toInt()))
        ContactPhotos.putForTest(people[5], portrait(0xFFA18CD1.toInt(), 0xFFFBC2EB.toInt()))
        ContactPhotos.putForTest(people[8], portrait(0xFFF6D365.toInt(), 0xFFFDA085.toInt()))
    }

    @Test fun recordContactsArc() {
        fakePhotos()
        val vm = freshViewModel()
        vm.contacts.publishForTest(people)
        vm.setMode(ArcMode.Contacts)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("CONTACTS").assertIsDisplayed()
        compose.onNodeWithContentDescription("Mum, favourite").assertExists()
        compose.onNodeWithContentDescription("Contacts (hold for dialer)").assertExists()
        compose.onRoot().captureRoboImage(File(shots, "contacts_arc.png").path, roborazziOptions = record)
    }

    /** Long names: set smaller (down to 85%) so they read in full where the arc bulges, only the rest fades at the rail. */
    @Test fun recordContactsArcLongNames() {
        val vm = freshViewModel()
        vm.contacts.publishForTest(
            listOf(
                Contact(21, "la", "Alexandria Montgomery-Fitzgerald", starred = true),
                Contact(22, "lb", "Bartholomew Christopherson", starred = false),
                Contact(23, "lc", "Catherine Elizabeth Worthington", starred = false),
                Contact(24, "ld", "Dr. Muhammad Abdullah Al-Rashidi", starred = false),
                Contact(25, "le", "Evangeline Rosalind", starred = false),
                Contact(26, "lf", "Fatima Zahra", starred = false),
                Contact(27, "lg", "Guillermo Hernández-Villanueva", starred = false),
                Contact(28, "lh", "Hiroshi Yamamoto", starred = false),
                Contact(29, "li", "Isabella Konstantinopoulou", starred = false),
                Contact(30, "lj", "Jo", starred = false),
                Contact(31, "lk", "Kwame Nkrumah-Boateng Asante", starred = false),
                Contact(32, "ll", "Leopoldina", starred = false),
            )
        )
        vm.setMode(ArcMode.Contacts)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithContentDescription("Alexandria Montgomery-Fitzgerald, favourite").assertExists()
        compose.onRoot().captureRoboImage(File(shots, "contacts_arc_long_names.png").path, roborazziOptions = record)
    }

    @Test fun recordContactsArcLeftHanded() {
        fakePhotos()
        val vm = freshViewModel()
        vm.prefs.arcLeftHanded.set(true)
        vm.contacts.publishForTest(people)
        vm.setMode(ArcMode.Contacts)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)
        compose.onRoot().captureRoboImage(File(shots, "contacts_arc_left_hand.png").path, roborazziOptions = record)
    }

    @Test fun recordPermissionCard() {
        val vm = freshViewModel()
        vm.contacts.publishForTest(emptyList(), granted = false)
        vm.setMode(ArcMode.Contacts)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("ALLOW CONTACTS").assertExists()
        compose.onNodeWithText("OPEN DIALER").assertExists()
        compose.onRoot().captureRoboImage(File(shots, "contacts_permission_card.png").path, roborazziOptions = record)
    }

    @Test fun recordNoContacts() {
        val vm = freshViewModel()
        vm.contacts.publishForTest(emptyList(), granted = true)
        vm.setMode(ArcMode.Contacts)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("NO CONTACTS").assertExists()
    }

    /** Contacts mode: a tap opens the dialer for the contact and a long-press its menu; no app is launched or targeted. */
    @Test fun contactRowsActOnTheContactNeverOnApps() {
        val vm = freshViewModel()
        vm.contacts.numbersForTest = { listOf(PhoneNumber("+971 50 111 2222", "Mobile", primary = true)) }
        vm.contacts.publishForTest(people)
        vm.setMode(ArcMode.Contacts)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(1500)
        val shadow = Shadows.shadowOf(ApplicationProvider.getApplicationContext<Application>())
        while (shadow.nextStartedActivity != null) Unit
        val launchesBefore = vm.prefs.usage.value

        compose.onNodeWithContentDescription("Zia Khan, favourite").performClick()
        // The number is looked up off the main thread before the dialer opens: wait for it (a loaded machine is slow).
        var started: Intent? = null
        repeat(40) {
            compose.mainClock.advanceTimeBy(100)
            started = started ?: shadow.nextStartedActivity
            if (started != null) return@repeat
            Thread.sleep(25)
        }
        assertEquals("a tap dials the contact", Intent.ACTION_DIAL, started?.action)
        assertTrue(started?.dataString.orEmpty().startsWith("tel:"))
        assertNull("nothing else was started", shadow.nextStartedActivity)
        assertEquals("no app launch was recorded", launchesBefore, vm.prefs.usage.value)
        assertEquals(ArcMode.Contacts, vm.mode.value)

        compose.onNodeWithContentDescription("Zia Khan, favourite").performSemanticsAction(SemanticsActions.OnLongClick)
        // The menu reads WhatsApp / video details off the main thread before it shows.
        repeat(40) {
            if (compose.onAllNodesWithText("OPEN CONTACT").fetchSemanticsNodes().isNotEmpty()) return@repeat
            compose.mainClock.advanceTimeBy(100)
            Thread.sleep(25)
        }
        assertNull("no app options menu", vm.actionTarget.value)
        compose.onNodeWithText("OPEN CONTACT").assertExists()
        assertNull(shadow.nextStartedActivity)
        vm.contacts.numbersForTest = null
    }

    @Composable
    private fun OnScrim(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)), contentAlignment = Alignment.BottomCenter) { content() }
    }

    @Test fun recordLongPressMenu() {
        fakePhotos()
        val vm = freshViewModel()
        val menu = ContactMenu(
            people[0],
            listOf(PhoneNumber("+971 50 123 4567", "Mobile", primary = true), PhoneNumber("+971 4 222 3333", "Home")),
            whatsApp = "com.whatsapp",
            video = dev.arc.launcher.data.contacts.VideoCall(android.net.Uri.parse("content://com.android.contacts/data/7"), "vnd.android.cursor.item/vnd.com.whatsapp.video.call", "WhatsApp"),
        )
        compose.setContent { ArcTestTheme(vm) { OnScrim { ArcSheet { ContactMenuContent(menu) {} } } } }
        compose.onNodeWithText("WHATSAPP").assertExists()
        compose.onNodeWithText("OPEN CONTACT").assertExists()
        compose.onRoot().captureRoboImage(File(shots, "contact_menu.png").path, roborazziOptions = record)
    }

    @Test fun recordNumberChooser() {
        val vm = freshViewModel()
        val numbers = listOf(
            PhoneNumber("+971 50 123 4567", "Mobile", primary = true),
            PhoneNumber("+971 4 222 3333", "Work"),
            PhoneNumber("+44 20 7946 0000", "Home"),
        )
        compose.setContent {
            ArcTestTheme(vm) { OnScrim { ArcSheet { NumberChooserContent(people[1], numbers, "+971 4 222 3333", NumberPurpose.CALL) {} } } }
        }
        compose.onNodeWithText("LAST USED", substring = true).assertExists()
        compose.onRoot().captureRoboImage(File(shots, "number_chooser.png").path, roborazziOptions = record)
    }

    @Test fun recordExplainers() {
        val vm = freshViewModel()
        compose.setContent { ArcTestTheme(vm) { OnScrim { ArcSheet { ConsentContent(ConsentKind.CONTACTS, null, {}, {}, {}) } } } }
        compose.onNodeWithText("Show your contacts on the arc: one tap opens the dialer with their number. Contacts stay on this phone.").assertExists()
        compose.onRoot().captureRoboImage(File(shots, "contacts_explainer.png").path, roborazziOptions = record)
    }

    @Test fun recordCallExplainer() {
        val vm = freshViewModel()
        compose.setContent { ArcTestTheme(vm) { OnScrim { ArcSheet { ConsentContent(ConsentKind.CALL_PHONE, null, {}, {}, {}) } } } }
        compose.onNodeWithText("Call directly from the arc?").assertExists()
        compose.onRoot().captureRoboImage(File(shots, "call_explainer.png").path, roborazziOptions = record)
    }
}
