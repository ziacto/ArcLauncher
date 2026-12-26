package dev.arc.launcher.data.agent

import dev.arc.launcher.ui.theme.SkinKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How the agent's pointer looks, one per skin. */
enum class ArrowStyle {
    /** Sharp neon chevron + bracket target box. */
    CHEVRON,
    /** Blinking block cursor `▌` with a glyph trail. */
    BLOCK_CURSOR,
    /** Ember with a spark trail. */
    EMBER,
    /** Crystal shard with a frost ring. */
    SHARD,
    /** Droplet; a ripple on tap. */
    DROPLET,
    /** Soft wisp. */
    WISP,
    /** Chunky pixel arrow (no anti-aliasing) + square target. */
    PIXEL,
    /** Plain white circle cursor. */
    CIRCLE,
}

/**
 * The overlay lives in the accessibility service's window, outside ARC's compose tree. ArcApp publishes
 * the current skin and colours here; the overlay reads them when it draws.
 */
data class AgentLook(
    val skin: SkinKind = SkinKind.HUD,
    val accent: Int = 0xFFFF3347.toInt(),
    val secondary: Int = 0xFFFF3347.toInt(),
    val panel: Int = 0xF20A0C10.toInt(),
    val ink: Int = 0xFFE6EDF3.toInt(),
    val inkDim: Int = 0xFF7D8590.toInt(),
    val onAccent: Int = 0xFF05070A.toInt(),
    /** Panel corner radius in dp (0 for square skins). */
    val cornerDp: Float = 14f,
    val monospace: Boolean = true,
    /** Occasion skins (New Year / flags) decorate the HUD look. */
    val gala: Boolean = false,
) {
    val arrow: ArrowStyle get() = arrowFor(skin)

    companion object {
        fun arrowFor(kind: SkinKind): ArrowStyle = when (kind) {
            SkinKind.HUD -> ArrowStyle.CHEVRON
            SkinKind.TERMINAL -> ArrowStyle.BLOCK_CURSOR
            SkinKind.EMBER -> ArrowStyle.EMBER
            SkinKind.FROST -> ArrowStyle.SHARD
            SkinKind.DEPTH -> ArrowStyle.DROPLET
            SkinKind.DRIFT -> ArrowStyle.WISP
            SkinKind.RETRO -> ArrowStyle.PIXEL
            SkinKind.MINIMAL -> ArrowStyle.CIRCLE
        }
    }
}

object AgentTheme {
    private val _look = MutableStateFlow(AgentLook())
    val look: StateFlow<AgentLook> = _look

    fun publish(look: AgentLook) {
        _look.value = look
    }
}
