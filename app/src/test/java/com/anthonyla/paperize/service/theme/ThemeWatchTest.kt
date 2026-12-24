package com.anthonyla.paperize.service.theme

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThemeWatchTest {
    private var dark = false
    private var repaints = 0

    private fun TestScope.settle() {
        advanceTimeBy(ThemeWatch.SETTLE * 2)
        runCurrent()
    }

    private fun TestScope.watch() = ThemeWatch(backgroundScope, { dark }, { repaints++ }).also { it.start() }

    @Test fun `a flip to dark repaints exactly once`() = runTest {
        val watch = watch()
        dark = true
        watch.onConfigurationChanged()
        settle()
        assertEquals(1, repaints)
    }

    @Test fun `a flip back to light repaints once more`() = runTest {
        val watch = watch()
        dark = true
        watch.onConfigurationChanged()
        settle()
        dark = false
        watch.onConfigurationChanged()
        settle()
        assertEquals(2, repaints)
    }

    @Test fun `a configuration change that keeps the theme does not repaint`() = runTest {
        val watch = watch()
        repeat(3) { watch.onConfigurationChanged() }
        settle()
        assertEquals(0, repaints)
    }

    @Test fun `a storm of configuration changes paints once, after it settles`() = runTest {
        val watch = watch()
        dark = true
        repeat(6) {
            watch.onConfigurationChanged()
            advanceTimeBy(ThemeWatch.SETTLE / 4)
        }
        assertEquals(0, repaints)
        settle()
        assertEquals(1, repaints)
    }

    @Test fun `a flip undone before it settles does not repaint`() = runTest {
        val watch = watch()
        dark = true
        watch.onConfigurationChanged()
        advanceTimeBy(ThemeWatch.SETTLE / 2)
        dark = false
        watch.onConfigurationChanged()
        settle()
        assertEquals(0, repaints)
    }

    @Test fun `nothing repaints before the settle time has passed`() = runTest {
        val watch = watch()
        dark = true
        watch.onConfigurationChanged()
        advanceTimeBy(ThemeWatch.SETTLE - ThemeWatch.SETTLE / 10)
        runCurrent()
        assertEquals(0, repaints)
    }
}
