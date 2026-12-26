package dev.arc.launcher.robo

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.Muse
import dev.arc.launcher.data.ai.MuseHost
import dev.arc.launcher.data.ai.ToolDeps
import dev.arc.launcher.data.voice.VoiceHooks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class MuseHostTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val realCreate = MuseHost.create
    private var created = 0

    @Before
    fun setUp() {
        MuseHost.reset()
        MuseHost.create = { c, f -> created++; Muse(c, f) }
    }

    @After
    fun tearDown() {
        MuseHost.reset()
        MuseHost.create = realCreate
    }

    @Test
    fun oneMusePerProcessSharedWithVoice() {
        assertNull(MuseHost.peek())
        val a = MuseHost.get(ctx)
        val b = MuseHost.get(ctx.applicationContext)
        assertSame(a, b)
        assertEquals(1, created)
        // Hands-free voice drives the same instance, and its agent hooks work without the ViewModel.
        assertSame(a, VoiceHooks.muse)
        assertTrue(VoiceHooks.agentCancel != null && VoiceHooks.agentConfirm != null)
    }

    @Test(expected = IllegalStateException::class)
    fun refusesBackgroundThreads() {
        var error: Throwable? = null
        Thread { error = runCatching { MuseHost.get(ctx) }.exceptionOrNull() }.apply { start(); join() }
        throw error ?: AssertionError("created off the main thread")
    }

    @Test
    fun uiDepsWinWhileAttachedAndOnlyTheirOwnerDetaches() {
        val settings = AiSettings.get(ctx)
        fun fake() = MuseHost.headless(ctx, settings).let {
            ToolDeps(it.context, { emptyList() }, {}, { true }, { true }, { listOf("ui") }, { emptyList() }, settings)
        }
        assertTrue("ui" !in MuseHost.deps(ctx, settings).themeNames())

        val first = MuseHost.attach { fake() }
        assertEquals(listOf("ui"), MuseHost.deps(ctx, settings).themeNames())
        // A recomposed UI attaches again before the old one disposes: the stale detach must not drop it.
        val second = MuseHost.attach { fake() }
        MuseHost.detach(first)
        assertEquals(listOf("ui"), MuseHost.deps(ctx, settings).themeNames())
        MuseHost.detach(second)
        assertTrue("headless deps after detach", "ui" !in MuseHost.deps(ctx, settings).themeNames())
    }

    @Test
    fun headlessThemeAndLayoutWriteTheLauncherPrefs() {
        val sp = ctx.getSharedPreferences("arc_prefs", Context.MODE_PRIVATE)
        sp.edit(commit = true) { clear() }
        val deps = MuseHost.headless(ctx, AiSettings.get(ctx))
        val theme = deps.themeNames()[1]
        assertTrue(deps.setTheme(theme.uppercase()))
        assertEquals(1, sp.getInt("accent", 0))
        assertTrue(deps.setLayout("terminal"))
        assertEquals(4, sp.getInt("layout", 0))
        assertTrue(!deps.setTheme("no such theme") && !deps.setLayout("no such layout"))
    }
}
