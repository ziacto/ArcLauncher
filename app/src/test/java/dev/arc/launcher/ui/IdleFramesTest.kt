package dev.arc.launcher.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * Battery guard: once the user stops touching the screen (8s), no layout may keep writing state,
 * because every state write means another rendered frame. Ambient motion is ON here on purpose.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class IdleFramesTest {
    @get:Rule val compose = createComposeRule()

    private fun idleWrites(layout: Int, accent: Int = 0): List<String> {
        val vm = freshViewModel(layout = layout, accent = accent)
        ApplicationProvider.getApplicationContext<Application>()
            .getSharedPreferences("arc_prefs", Context.MODE_PRIVATE).edit(commit = true) { putBoolean("ambient", true) }
        vm.prefs.ambient.set(true)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        compose.mainClock.advanceTimeBy(2_000)
        // Same interaction as the on-device sweep: drag/fling up and down, a swipe from the bottom,
        // open and close search, then go idle.
        compose.onRoot().performTouchInput {
            swipeUp(startY = height * .7f, endY = height * .45f, durationMillis = 200)
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onRoot().performTouchInput {
            swipeDown(startY = height * .45f, endY = height * .7f, durationMillis = 200)
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onRoot().performTouchInput {
            swipe(Offset(width * .28f, height * .93f), Offset(width * .28f, height * .62f), durationMillis = 200)
        }
        compose.mainClock.advanceTimeBy(1_200)
        vm.overlay.value = dev.arc.launcher.Overlay.Search
        compose.mainClock.advanceTimeBy(800)
        vm.overlay.value = dev.arc.launcher.Overlay.None
        vm.reset()
        // Let animations finish, then pass the 8s idle timeout (the idle check reads SystemClock).
        compose.mainClock.advanceTimeBy(3_000)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(12))
        compose.mainClock.advanceTimeBy(3_000)

        val writes = mutableListOf<String>()
        val handle = Snapshot.registerApplyObserver { changed, _ ->
            changed.forEach { obj ->
                // The header clocks legitimately tick once a minute with the wall-clock time. Whether that
                // tick lands in this window depends on the real time of day, so it's excluded; any other
                // write (an animation or polling loop) still fails the test.
                val v = (obj as? androidx.compose.runtime.State<*>)?.value
                if (v is Long && kotlin.math.abs(v - System.currentTimeMillis()) < 10 * 60_000L) return@forEach
                writes += obj.toString().take(140)
            }
        }
        compose.mainClock.advanceTimeBy(5_000)
        handle.dispose()
        return writes
    }

    private fun check(layout: Int, name: String, accent: Int = 0) {
        val writes = idleWrites(layout, accent)
        val summary = writes.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8)
        println("[$name] idle state writes in 5s: ${writes.size} ${summary.joinToString { "${it.value}× ${it.key}" }}")
        assertEquals("$name keeps writing state while idle: $summary", 0, writes.size)
    }

    @Test fun arcIsStillWhenIdle() = check(0, "ARC")
    @Test fun bubbleIsStillWhenIdle() = check(1, "BUBBLE")
    @Test fun terminalIsStillWhenIdle() = check(4, "TERMINAL")
    @Test fun orbitIsStillWhenIdle() = check(5, "ORBIT")
    @Test fun retroIsStillWhenIdle() = check(6, "RETRO")
    @Test fun dotMatrixIsStillWhenIdle() = check(7, "DOT")

    // Occasion backdrops animate (fireworks, waving flag, turning chakra) only on the shared clock.
    private fun occasion(name: String) = dev.arc.launcher.ui.theme.Accents.indexOfFirst { it.name == name }
    @Test fun newYearIsStillWhenIdle() = check(0, "NEW YEAR", occasion("NEW YEAR"))
    @Test fun uaeFlagIsStillWhenIdle() = check(0, "UAE", occasion("UAE"))
    @Test fun indiaFlagIsStillWhenIdle() = check(0, "INDIA", occasion("INDIA"))

    // Element shaders/particles (and their tap reactions) also ride only the shared clock.
    @Test fun fireIsStillWhenIdle() = check(0, "FIRE", occasion("FIRE"))
    @Test fun waterIsStillWhenIdle() = check(0, "WATER", occasion("WATER"))
    @Test fun iceIsStillWhenIdle() = check(0, "ICE", occasion("ICE"))
    @Test fun airIsStillWhenIdle() = check(0, "AIR", occasion("AIR"))
}
