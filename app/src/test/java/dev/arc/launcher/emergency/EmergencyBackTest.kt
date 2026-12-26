package dev.arc.launcher.emergency

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.emergency.EmergencyMode
import dev.arc.launcher.ui.emergency.EmergencyHost
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** BACK in emergency mode peels one layer (an open guide page first) and then leaves emergency mode; it never dials. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class EmergencyBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @After fun off() = EmergencyMode.setActive(false)

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun backLeavesEmergencyModeFromItsHome() {
        EmergencyMode.init(compose.activity)
        EmergencyMode.setActive(true)
        compose.setContent { EmergencyHost() }
        compose.onNodeWithText("Share my location").assertExists()
        back()
        assertFalse(EmergencyMode.active.value)
        compose.onNodeWithText("Share my location").assertDoesNotExist()
    }

    @Test fun backClosesTheGuideBeforeLeaving() {
        EmergencyMode.init(compose.activity)
        EmergencyMode.setActive(true)
        compose.setContent { EmergencyHost() }
        compose.onNodeWithText("First aid & survival guide", substring = true).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Share my location").assertDoesNotExist()
        back()
        assertTrue("first BACK only closes the guide", EmergencyMode.active.value)
        compose.onNodeWithText("Share my location").assertExists()
        back()
        assertFalse(EmergencyMode.active.value)
    }
}
