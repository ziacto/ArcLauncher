package dev.arc.launcher.agent

import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.NodeView
import dev.arc.launcher.data.agent.ScreenReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class FakeNode(
    override val className: String = "android.widget.FrameLayout",
    override val text: String? = null,
    override val contentDescription: String? = null,
    override val hint: String? = null,
    override val viewId: String? = null,
    override val clickable: Boolean = false,
    override val longClickable: Boolean = false,
    override val editable: Boolean = false,
    override val scrollable: Boolean = false,
    override val checkable: Boolean = false,
    override val checked: Boolean = false,
    override val selected: Boolean = false,
    override val focused: Boolean = false,
    override val password: Boolean = false,
    override val visible: Boolean = true,
    override val bounds: Box = Box(0, 0, 1080, 2400),
    val kids: List<FakeNode> = emptyList(),
) : NodeView {
    override val childCount get() = kids.size
    override fun child(i: Int): NodeView? = kids.getOrNull(i)
}

class ScreenReaderTest {
    private val screen = Box(0, 0, 1080, 2400)

    private fun chat() = FakeNode(kids = listOf(
        FakeNode("android.widget.TextView", text = "Sara", bounds = Box(0, 0, 1080, 120)),
        FakeNode("android.widget.EditText", hint = "Message", editable = true, clickable = true, viewId = "com.whatsapp:id/entry", bounds = Box(0, 2200, 900, 2300)),
        FakeNode("android.widget.ImageButton", contentDescription = "Send", clickable = true, viewId = "com.whatsapp:id/send", bounds = Box(900, 2200, 1080, 2300)),
        FakeNode("android.widget.EditText", text = "hunter2", editable = true, password = true, bounds = Box(0, 1000, 1080, 1100)),
        FakeNode("android.widget.Button", text = "Offscreen", clickable = true, bounds = Box(0, 3000, 100, 3100)),
        FakeNode("android.widget.Button", text = "Hidden", clickable = true, visible = false, bounds = Box(0, 500, 100, 600)),
    ))

    @Test
    fun numbersActionableNodesWithRolesAndIds() {
        val s = ScreenReader.snapshot(chat(), screen, "com.whatsapp", "Sara")
        assertEquals(3, s.nodes.size)
        assertEquals(listOf(1, 2, 3), s.nodes.map { it.id })
        assertTrue(s.text.startsWith("App: com.whatsapp · \"Sara\""))
        assertTrue(s.text, s.text.contains("[1] field \"hint: Message\" (editable) #entry @450,2250"))
        assertTrue(s.text.contains("[2] button \"Send\" #send"))
        assertTrue("static text goes to context", s.text.contains("· Sara"))
    }

    @Test
    fun neverExposesPasswordTextAndPrunesOffscreenAndInvisible() {
        val s = ScreenReader.snapshot(chat(), screen, "com.whatsapp", "")
        assertFalse(s.text.contains("hunter2"))
        val pw = s.nodes.single { it.password }
        assertEquals("•••", pw.label)
        assertEquals("password-field", pw.role)
        assertFalse(s.text.contains("Offscreen"))
        assertFalse(s.text.contains("Hidden"))
    }

    @Test
    fun capsNodesAndCharacters() {
        val many = FakeNode(kids = List(400) { i -> FakeNode("android.widget.Button", text = "Button number $i with a fairly long label", clickable = true, bounds = Box(0, i * 5, 1080, i * 5 + 4)) })
        val s = ScreenReader.snapshot(many, screen, "pkg", "")
        assertTrue(s.nodes.size <= ScreenReader.MAX_NODES)
        assertTrue(s.text.length <= ScreenReader.MAX_CHARS)
        assertTrue(s.text.contains("more elements not shown"))
    }
}
