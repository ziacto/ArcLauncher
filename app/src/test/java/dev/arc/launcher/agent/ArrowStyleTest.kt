package dev.arc.launcher.agent

import dev.arc.launcher.data.agent.AgentLook
import dev.arc.launcher.data.agent.ArrowStyle
import dev.arc.launcher.ui.theme.SkinKind
import org.junit.Assert.assertEquals
import org.junit.Test

class ArrowStyleTest {
    @Test
    fun everySkinHasItsOwnArrow() {
        val styles = SkinKind.entries.associateWith { AgentLook.arrowFor(it) }
        assertEquals(SkinKind.entries.size, styles.values.toSet().size)
        assertEquals(ArrowStyle.CHEVRON, styles[SkinKind.HUD])
        assertEquals(ArrowStyle.BLOCK_CURSOR, styles[SkinKind.TERMINAL])
        assertEquals(ArrowStyle.PIXEL, styles[SkinKind.RETRO])
        assertEquals(ArrowStyle.CIRCLE, styles[SkinKind.MINIMAL])
    }
}
