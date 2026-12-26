package dev.arc.launcher.robo

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import dev.arc.launcher.data.ArcStyleIds
import dev.arc.launcher.data.Prefs
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 29, 33, 36])
class PrefsTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun raw() = ctx.getSharedPreferences("arc_prefs", Context.MODE_PRIVATE)

    @Before
    fun clear() = raw().edit(commit = true) { clear() }

    @Test
    fun defaults() {
        val p = Prefs(ctx)
        assertEquals(0, p.layout.value)
        assertEquals(0, p.accent.value)
        assertEquals(0, p.iconStyle.value)
        assertTrue(p.favorites.value.isEmpty())
        assertTrue(p.hidden.value.isEmpty())
        assertTrue(p.glass.value)
        assertTrue(p.showLabels.value)
        assertFalse(p.onboarded.value)
        assertFalse(p.matchLockScreen.value)
    }

    @Test
    fun removedLayoutsMigrateToArc() {
        for (old in listOf(2, 3, 99, -1)) {
            raw().edit(commit = true) { putInt("layout", old) }
            assertEquals("stored layout $old", 0, Prefs(ctx).layout.value)
        }
        raw().edit(commit = true) { putInt("layout", 4) }
        assertEquals(4, Prefs(ctx).layout.value)
    }

    @Test
    fun setLayoutRejectsRemovedIds() {
        val p = Prefs(ctx)
        p.setLayout(1)
        p.setLayout(2)
        p.setLayout(3)
        assertEquals(1, p.layout.value)
        assertEquals(1, Prefs(ctx).layout.value) // persisted
    }

    @Test
    fun neonToggleMigratesToNeonIconStyle() {
        raw().edit(commit = true) { putBoolean("neon_icons", true) }
        assertEquals(1, Prefs(ctx).iconStyle.value)
    }

    @Test
    fun iconStyleRejectsOutOfRange() {
        val p = Prefs(ctx)
        p.setIconStyle(5)
        p.setIconStyle(6)
        p.setIconStyle(-1)
        assertEquals(5, p.iconStyle.value)
    }

    @Test
    fun accentPersists() {
        Prefs(ctx).setAccent(9)
        assertEquals(9, Prefs(ctx).accent.value)
    }

    @Test
    fun favoritesToggleAndMove() = runTest {
        val p = Prefs(ctx)
        p.favorites.test {
            assertEquals(emptyList<String>(), awaitItem())
            p.toggleFavorite("a"); assertEquals(listOf("a"), awaitItem())
            p.toggleFavorite("b"); assertEquals(listOf("a", "b"), awaitItem())
            p.toggleFavorite("c"); assertEquals(listOf("a", "b", "c"), awaitItem())
            p.moveFavorite("c", -1); assertEquals(listOf("a", "c", "b"), awaitItem())
            p.moveFavorite("a", -1) // already first: no emission
            p.toggleFavorite("c"); assertEquals(listOf("a", "b"), awaitItem())
            expectNoEvents()
        }
        assertEquals(listOf("a", "b"), Prefs(ctx).favorites.value)
    }

    @Test
    fun hidingRemovesFromFavorites() {
        val p = Prefs(ctx)
        p.toggleFavorite("x")
        p.setHidden("x", true)
        assertTrue("x" in p.hidden.value)
        assertFalse("x" in p.favorites.value)
        p.setHidden("x", false)
        assertFalse("x" in Prefs(ctx).hidden.value)
    }

    @Test
    fun launchUsageCountsAndPersists() {
        val p = Prefs(ctx)
        repeat(3) { p.recordLaunch("app.a") }
        p.recordLaunch("app.b")
        val reloaded = Prefs(ctx).usage.value
        assertEquals(3, reloaded["app.a"]?.count)
        assertEquals(1, reloaded["app.b"]?.count)
    }

    @Test
    fun arcStyleDefaultsAreTodaysLook() {
        val p = Prefs(ctx)
        assertEquals(ArcStyleIds.SWEEP_CLASSIC, p.arcSweep.value)
        assertFalse(p.arcLeftHanded.value)
        assertEquals(ArcStyleIds.DENSITY_CLASSIC, p.arcDensity.value)
        assertFalse(p.arcDialCompact.value)
        assertEquals(ArcStyleIds.DENSITY_CLASSIC, p.arcDensityOf(p.arcDensity.value, p.compact.value))
    }

    @Test
    fun arcStyleOutOfRangeReadsDefault() {
        raw().edit(commit = true) { putInt("arc_sweep", 9); putInt("arc_density", -1) }
        val p = Prefs(ctx)
        assertEquals(ArcStyleIds.SWEEP_CLASSIC, p.arcSweep.value)
        assertEquals(ArcStyleIds.DENSITY_CLASSIC, p.arcDensity.value)
        p.arcSweep.set(7)
        assertEquals(ArcStyleIds.SWEEP_CLASSIC, p.arcSweep.value)
    }

    @Test
    fun arcStylePersistsAndDensitySharesCompactSwitch() {
        val p = Prefs(ctx)
        p.arcSweep.set(ArcStyleIds.SWEEP_WIDE)
        p.arcLeftHanded.set(true)
        p.arcDialCompact.set(true)
        p.setArcDensity(ArcStyleIds.DENSITY_COMPACT)
        assertTrue("compact density turns the shared switch on", p.compact.value)
        val q = Prefs(ctx)
        assertEquals(ArcStyleIds.SWEEP_WIDE, q.arcSweep.value)
        assertTrue(q.arcLeftHanded.value)
        assertTrue(q.arcDialCompact.value)
        assertEquals(ArcStyleIds.DENSITY_COMPACT, q.arcDensityOf(q.arcDensity.value, q.compact.value))
        q.setArcDensity(ArcStyleIds.DENSITY_COMFORTABLE)
        assertFalse(q.compact.value)
        assertEquals(ArcStyleIds.DENSITY_COMFORTABLE, q.arcDensityOf(q.arcDensity.value, q.compact.value))
        // Existing compact users (switch on, no ARC STYLE pick yet) see COMPACT selected.
        raw().edit(commit = true) { clear(); putBoolean("compact", true) }
        val old = Prefs(ctx)
        assertEquals(ArcStyleIds.DENSITY_COMPACT, old.arcDensityOf(old.arcDensity.value, old.compact.value))
    }
}
