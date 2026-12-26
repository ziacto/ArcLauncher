@file:OptIn(ExperimentalTextApi::class)

package dev.arc.launcher.ui.theme

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.arc.launcher.R

/*
 * Bundled OFL fonts (licences in assets/licenses/):
 *  - Space Grotesk (variable wght 300–700): clock, titles, body.
 *  - JetBrains Mono (variable wght 100–800): HUD readouts, rail letters, telemetry, chips.
 * Both are variable fonts; each weight is a named instance of the one file.
 */

private fun variable(res: Int, vararg weights: Int) = FontFamily(
    weights.map { w ->
        Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    }
)

/** Geometric grotesk for the clock, titles and body copy. */
val Sans: FontFamily = variable(R.font.space_grotesk, 300, 400, 500, 600, 700)

/** Monospace for everything HUD. */
val MonoFamily: FontFamily = variable(R.font.jetbrains_mono, 200, 300, 400, 500, 600, 700, 800)

/**
 * The type scale. Sizes match what the screens already used so nothing reflows;
 * only the faces change.
 */
object Type {
    /**
     * The big home clock keeps the system font's Thin weight: it's the signature of the Arc + Rail look,
     * and Space Grotesk's lightest weight (300) reads noticeably heavier.
     */
    val Display = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Thin, fontSize = 64.sp, letterSpacing = 2.sp)
    val Title = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Light, fontSize = 26.sp)
    val Body = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 15.sp)
    val Label = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 13.sp)
    val Mono = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 1.5.sp)
}
