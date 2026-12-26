package dev.arc.launcher.robo

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.LockWallpaper
import dev.arc.launcher.ui.theme.Accents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every theme must paint real, size-correct lock-screen art (native graphics, not a stub). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [26, 29, 33, 36])
class LockWallpaperTest {

    private fun distinctColours(b: Bitmap): Int {
        val seen = HashSet<Int>()
        val stepX = b.width / 24
        val stepY = b.height / 48
        for (y in 0 until b.height step stepY) for (x in 0 until b.width step stepX) seen += b.getPixel(x, y)
        return seen.size
    }

    @Test
    fun everyThemeRendersAtPhoneSizes() {
        for (theme in Accents) for ((w, h) in listOf(1080 to 2400, 720 to 1280)) {
            val bmp = LockWallpaper.renderThemeArt(theme, w, h)
            assertEquals("${theme.name} width", w, bmp.width)
            assertEquals("${theme.name} height", h, bmp.height)
            assertTrue("${theme.name} ${w}x$h looks blank", distinctColours(bmp) > 8)
            bmp.recycle()
        }
    }

    @Test
    fun renderingIsDeterministic() {
        val theme = Accents.first { it.name == "FIRE" }
        val a = LockWallpaper.renderThemeArt(theme, 360, 640)
        val b = LockWallpaper.renderThemeArt(theme, 360, 640)
        assertTrue("same theme should paint the same art", a.sameAs(b))
    }
}
