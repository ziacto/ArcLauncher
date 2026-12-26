package dev.arc.launcher.data.agent

/** A voice-mouse command: the user steers Andy's pointer by voice and clicks where it is. */
sealed interface MouseCommand {
    data object On : MouseCommand
    data object Off : MouseCommand
    /** Move by a fraction of the screen width (both axes, so steps look the same up and sideways). */
    data class Move(val dx: Float, val dy: Float) : MouseCommand
    /** Jump to the element whose label matches. */
    data class MoveTo(val label: String) : MouseCommand
    data object Click : MouseCommand
    data object DoubleClick : MouseCommand
    data object LongPress : MouseCommand
}

/**
 * Voice mouse: like Android's Voice Access, for people who can't touch the screen. "Mouse on" shows the
 * pointer; "up / down / left / right (a little / a lot)", "move to Save" and "click" drive it. Parsed on the
 * phone with no model call, so every step answers at once. Direction words only count while the mouse is on,
 * so "go left" still scrolls otherwise.
 */
object VoiceMouse {
    // "Air mouse" is what many people call a pointer they steer without touching, so it works as a name too.
    private val on = setOf(
        "mouse on", "voice mouse", "show pointer", "show the pointer", "show mouse", "start mouse", "pointer on",
        "air mouse", "open air mouse", "start air mouse", "air mouse on", "turn on air mouse", "open the air mouse",
        "open mouse", "open voice mouse", "turn on the mouse", "mouse mode",
    )
    private val off = setOf(
        "mouse off", "hide pointer", "hide the pointer", "hide mouse", "stop mouse", "pointer off", "close mouse",
        "close air mouse", "air mouse off", "stop air mouse", "turn off air mouse", "exit mouse", "exit air mouse",
    )
    private val click = setOf("click", "tap", "select", "press", "click here", "tap here", "click it", "tap it", "open it")
    private val doubleClick = setOf("double click", "double tap", "click twice", "tap twice")
    private val longPress = setOf("long press", "hold", "press and hold", "long click", "hold it")

    const val STEP = 0.10f
    private const val SMALL = 0.04f
    private const val BIG = 0.28f

    fun parse(transcript: String, active: Boolean): MouseCommand? {
        val t = InstantCommands.normalize(transcript)
        if (t in on) return MouseCommand.On
        if (!active) return null
        if (t in off) return MouseCommand.Off
        if (t in doubleClick) return MouseCommand.DoubleClick
        if (t in longPress) return MouseCommand.LongPress
        if (t in click) return MouseCommand.Click
        Regex("^(?:move |go |pointer |mouse )?(up|down|left|right)(?: (a little|a bit|slightly|a lot|far|more))?$").matchEntire(t)?.let { m ->
            val size = when (m.groupValues[2]) {
                "a little", "a bit", "slightly" -> SMALL
                "a lot", "far" -> BIG
                else -> STEP
            }
            return when (m.groupValues[1]) {
                "up" -> MouseCommand.Move(0f, -size)
                "down" -> MouseCommand.Move(0f, size)
                "left" -> MouseCommand.Move(-size, 0f)
                else -> MouseCommand.Move(size, 0f)
            }
        }
        Regex("^(?:move to|go to|point at|point to|move on to) (?:the )?(.+?)(?: button)?$").matchEntire(t)?.let {
            return MouseCommand.MoveTo(it.groupValues[1])
        }
        return null
    }
}
