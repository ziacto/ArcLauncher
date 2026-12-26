package dev.arc.launcher.unit

import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.DeviceCommand
import dev.arc.launcher.data.agent.InstantCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstantCommandsTest {

    @Test
    fun scrollsInEveryDirection() {
        assertEquals(AgentAction.Scroll(null, "down", "Scroll down"), InstantCommands.parse("Scroll down"))
        assertEquals(AgentAction.Scroll(null, "up", "Scroll up"), InstantCommands.parse("please scroll up a bit"))
        assertEquals(AgentAction.Scroll(null, "left", "Scroll left"), InstantCommands.parse("go left"))
        assertEquals(AgentAction.Scroll(null, "down", "Scroll down"), InstantCommands.parse("Hey Andy, page down."))
    }

    @Test
    fun systemButtons() {
        assertEquals(AgentAction.Global("back", "Go back"), InstantCommands.parse("Go back"))
        assertEquals(AgentAction.Global("home", "Go home"), InstantCommands.parse("go home please"))
        assertEquals(AgentAction.Global("recents", "Show recent apps"), InstantCommands.parse("show recent apps"))
        assertEquals(AgentAction.Global("notifications", "Show notifications"), InstantCommands.parse("Open notifications"))
    }

    @Test
    fun opensAppsByName() {
        assertEquals(AgentAction.OpenApp("whatsapp", "Open whatsapp"), InstantCommands.parse("Open WhatsApp"))
        assertEquals(AgentAction.OpenApp("camera", "Open camera"), InstantCommands.parse("launch the camera app"))
        assertEquals(AgentAction.OpenApp("google maps", "Open google maps"), InstantCommands.parse("Andy open Google Maps"))
    }

    @Test
    fun againRepeatsOnlyAScroll() {
        val down = AgentAction.Scroll(null, "down", "Scroll down")
        assertEquals(down, InstantCommands.parse("again", last = down))
        assertEquals(down, InstantCommands.parse("a little more", last = down))
        assertNull(InstantCommands.parse("again", last = AgentAction.Global("home", "Go home")))
        assertNull(InstantCommands.parse("more"))
    }

    private fun device(text: String, last: AgentAction? = null) = (InstantCommands.parse(text, last) as? AgentAction.Device)?.command

    @Test
    fun phoneQuestionsAreAnsweredOnThePhone() {
        assertEquals(DeviceCommand.TIME, device("What time is it?"))
        assertEquals(DeviceCommand.TIME, device("Hey Andy, what's the time"))
        assertEquals(DeviceCommand.TIME, device("what time is it now"))
        assertEquals(DeviceCommand.DATE, device("What's the date?"))
        assertEquals(DeviceCommand.DATE, device("what day is it today"))
        assertEquals(DeviceCommand.DATE, device("What's today's date"))
        assertEquals(DeviceCommand.BATTERY, device("battery"))
        assertEquals(DeviceCommand.BATTERY, device("How much battery do I have?"))
        assertEquals(DeviceCommand.BATTERY, device("how much battery"))
    }

    @Test
    fun phoneSwitches() {
        assertEquals(DeviceCommand.VOLUME_UP, device("Volume up"))
        assertEquals(DeviceCommand.VOLUME_UP, device("turn up the volume please"))
        assertEquals(DeviceCommand.VOLUME_DOWN, device("volume down"))
        assertEquals(DeviceCommand.MUTE, device("Mute"))
        assertEquals(DeviceCommand.UNMUTE, device("unmute the phone"))
        assertEquals(DeviceCommand.TORCH_ON, device("Turn on the flashlight"))
        assertEquals(DeviceCommand.TORCH_ON, device("turn the torch on"))
        assertEquals(DeviceCommand.TORCH_ON, device("flashlight on"))
        assertEquals(DeviceCommand.TORCH_OFF, device("Turn off the torch."))
        assertEquals(DeviceCommand.TORCH_OFF, device("switch my flashlight off"))
        assertEquals(DeviceCommand.BRIGHTNESS, device("brightness up"))
        assertEquals(DeviceCommand.BRIGHTNESS, device("make the screen dimmer"))
        assertEquals(DeviceCommand.WIFI, device("Open Wi-Fi settings"))
        assertEquals(DeviceCommand.WIFI, device("wifi"))
        assertEquals(DeviceCommand.BLUETOOTH, device("open Bluetooth"))
        assertEquals(DeviceCommand.SCREENSHOT, device("Take a screenshot"))
        assertEquals(DeviceCommand.LOCK, device("lock the phone"))
        assertEquals(AgentAction.Device(DeviceCommand.LOCK, "Lock the phone"), InstantCommands.parse("Lock my phone"))
    }

    @Test
    fun againRepeatsVolumeButNotLock() {
        val up = AgentAction.Device(DeviceCommand.VOLUME_UP, "Volume up")
        assertEquals(up, InstantCommands.parse("again", last = up))
        assertEquals(up, InstantCommands.parse("a bit more", last = up))
        assertNull(InstantCommands.parse("again", last = AgentAction.Device(DeviceCommand.LOCK, "Lock the phone")))
        assertNull(InstantCommands.parse("once more", last = AgentAction.Device(DeviceCommand.SCREENSHOT, "Screenshot")))
    }

    @Test
    fun longerPhoneRequestsGoToTheModel() {
        assertNull(InstantCommands.parse("what time is it in Tokyo"))
        assertNull(InstantCommands.parse("what's the date of the next holiday"))
        assertNull(InstantCommands.parse("turn on wifi"))
        assertNull(InstantCommands.parse("turn on the flashlight and open the camera"))
        assertNull(InstantCommands.parse("set the volume to 50 percent"))
        assertNull(InstantCommands.parse("which apps use the most battery"))
        assertNull(InstantCommands.parse("take a screenshot and send it to Sara"))
        assertNull(InstantCommands.parse("lock the front door"))
        assertNull(InstantCommands.parse("mute WhatsApp notifications"))
    }

    @Test
    fun tasksAndQuestionsGoToTheModel() {
        assertNull(InstantCommands.parse("open WhatsApp and message Sara that I'm late"))
        assertNull(InstantCommands.parse("send an email to my friend Zia"))
        assertNull(InstantCommands.parse("open the settings to change my wallpaper"))
        assertNull(InstantCommands.parse("what's the weather"))
        assertNull(InstantCommands.parse("scroll down to the comments and like the first one"))
        assertNull(InstantCommands.parse(""))
    }
}
