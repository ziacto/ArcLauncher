package dev.arc.launcher.unit

import dev.arc.launcher.data.agent.MouseCommand
import dev.arc.launcher.data.agent.VoiceMouse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceMouseTest {
    @Test
    fun turnsOnFromAnywhereButOnlySteersWhileOn() {
        assertEquals(MouseCommand.On, VoiceMouse.parse("Hey Andy, mouse on", active = false))
        assertNull(VoiceMouse.parse("click", active = false))
        assertNull(VoiceMouse.parse("left", active = false)) // "go left" still scrolls when the mouse is off
        assertEquals(MouseCommand.Click, VoiceMouse.parse("Click.", active = true))
        assertEquals(MouseCommand.Off, VoiceMouse.parse("mouse off", active = true))
        assertEquals(MouseCommand.On, VoiceMouse.parse("Hey Andy, open air mouse", active = false))
        assertEquals(MouseCommand.Off, VoiceMouse.parse("close air mouse", active = true))
    }

    @Test
    fun movesBySizedSteps() {
        assertEquals(MouseCommand.Move(0f, VoiceMouse.STEP), VoiceMouse.parse("down", active = true))
        assertEquals(MouseCommand.Move(-0.04f, 0f), VoiceMouse.parse("left a little", active = true))
        assertEquals(MouseCommand.Move(0f, -0.28f), VoiceMouse.parse("move up a lot", active = true))
    }

    @Test
    fun jumpsToNamedButtonsAndClicksInEveryWay() {
        assertEquals(MouseCommand.MoveTo("display"), VoiceMouse.parse("Move to Display", active = true))
        assertEquals(MouseCommand.MoveTo("save"), VoiceMouse.parse("go to the save button", active = true))
        assertEquals(MouseCommand.DoubleClick, VoiceMouse.parse("double tap", active = true))
        assertEquals(MouseCommand.LongPress, VoiceMouse.parse("press and hold", active = true))
    }
}
