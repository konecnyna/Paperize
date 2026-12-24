package com.anthonyla.paperize.service.theme

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.service.theme.ThemeSource.BROADCAST
import com.anthonyla.paperize.service.theme.ThemeSource.COMPONENT_CALLBACKS
import com.anthonyla.paperize.service.theme.ThemeSource.LIVE_SERVICE
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThemeWatchTest {
    private var resourcesDark = false
    private var repaints = 0
    private var repaintOutcome: ThemeOutcome = ThemeOutcome.Repainted(setOf(ScreenType.LIVE))
    private val events = mutableListOf<ThemeEvent>()

    private fun TestScope.settle() {
        advanceTimeBy(ThemeWatch.SETTLE * 2)
        runCurrent()
    }

    private fun TestScope.watch() = ThemeWatch(
        backgroundScope,
        { resourcesDark },
        { repaints++; repaintOutcome },
        { events += it },
        { CLOCK }
    ).also { it.start() }

    @Test fun `an explicit flip to dark repaints exactly once even while resources still say light`() = runTest {
        val watch = watch()
        watch.onConfigurationChanged(dark = true, source = LIVE_SERVICE)
        settle()
        assertEquals(1, repaints)
        assertEquals(ThemeEvent(CLOCK, true, repaintOutcome, setOf(LIVE_SERVICE)), events.single())
    }

    @Test fun `an explicit flip back to light repaints once more`() = runTest {
        val watch = watch()
        watch.onConfigurationChanged(dark = true, source = COMPONENT_CALLBACKS)
        settle()
        watch.onConfigurationChanged(dark = false, source = COMPONENT_CALLBACKS)
        settle()
        assertEquals(2, repaints)
        assertEquals(listOf(true, false), events.map { it.dark })
    }

    @Test fun `an explicit value equal to the painted one does not repaint and says no change`() = runTest {
        val watch = watch()
        repeat(3) { watch.onConfigurationChanged(dark = false, source = LIVE_SERVICE) }
        settle()
        assertEquals(0, repaints)
        assertEquals(ThemeOutcome.NoChange, events.single().outcome)
    }

    @Test fun `an explicit storm paints once, after it settles`() = runTest {
        val watch = watch()
        repeat(6) {
            watch.onConfigurationChanged(dark = true, source = LIVE_SERVICE)
            advanceTimeBy(ThemeWatch.SETTLE / 4)
        }
        assertEquals(0, repaints)
        settle()
        assertEquals(1, repaints)
        assertEquals(1, events.size)
    }

    @Test fun `all three sources reporting one flip repaint once in total`() = runTest {
        val watch = watch()
        watch.onConfigurationChanged(dark = true, source = LIVE_SERVICE)
        watch.onConfigurationChanged(dark = true, source = COMPONENT_CALLBACKS)
        resourcesDark = true
        watch.onConfigurationChanged(source = BROADCAST)
        settle()
        assertEquals(1, repaints)
        assertEquals(setOf(LIVE_SERVICE, COMPONENT_CALLBACKS, BROADCAST), events.single().sources)
    }

    @Test fun `a late backstop broadcast after the flip settled does not repaint again`() = runTest {
        val watch = watch()
        watch.onConfigurationChanged(dark = true, source = COMPONENT_CALLBACKS)
        settle()
        resourcesDark = true
        watch.onConfigurationChanged(source = BROADCAST)
        settle()
        assertEquals(1, repaints)
        assertEquals(ThemeOutcome.NoChange, events.last().outcome)
    }

    @Test fun `a broadcast without a value trusts an explicit value from the same window over stale resources`() =
        runTest {
            val watch = watch()
            watch.onConfigurationChanged(dark = true, source = LIVE_SERVICE)
            watch.onConfigurationChanged(source = BROADCAST)
            settle()
            assertEquals(1, repaints)
            assertEquals(true, events.single().dark)
        }

    @Test fun `the broadcast alone still repaints from resources as a last resort`() = runTest {
        val watch = watch()
        resourcesDark = true
        watch.onConfigurationChanged(source = BROADCAST)
        settle()
        assertEquals(1, repaints)
    }

    @Test fun `a flip undone before it settles does not repaint and says no flip`() = runTest {
        val watch = watch()
        watch.onConfigurationChanged(dark = true, source = LIVE_SERVICE)
        advanceTimeBy(ThemeWatch.SETTLE / 2)
        watch.onConfigurationChanged(dark = false, source = LIVE_SERVICE)
        settle()
        assertEquals(0, repaints)
        assertEquals(ThemeOutcome.NoFlip, events.single().outcome)
    }

    @Test fun `nothing repaints before the settle time has passed`() = runTest {
        val watch = watch()
        watch.onConfigurationChanged(dark = true, source = LIVE_SERVICE)
        advanceTimeBy(ThemeWatch.SETTLE - ThemeWatch.SETTLE / 10)
        runCurrent()
        assertEquals(0, repaints)
        assertEquals(0, events.size)
    }

    @Test fun `a skip from the repainter is what gets recorded`() = runTest {
        repaintOutcome = ThemeOutcome.NightAwareOff
        val watch = watch()
        watch.onConfigurationChanged(dark = true, source = LIVE_SERVICE)
        settle()
        assertEquals(ThemeOutcome.NightAwareOff, events.single().outcome)
    }

    private companion object {
        const val CLOCK = 1_766_000_000_000L
    }
}
