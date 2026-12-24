package com.anthonyla.paperize.service.theme

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

fun interface ThemeRepainter {
    suspend fun repaint(): ThemeOutcome
}

fun interface ThemeEventSink {
    suspend fun record(event: ThemeEvent)
}

enum class ThemeSource { LIVE_SERVICE, COMPONENT_CALLBACKS, BROADCAST }

class ThemeWatch(
    private val scope: CoroutineScope,
    private val isDark: () -> Boolean,
    private val repainter: ThemeRepainter,
    private val sink: ThemeEventSink,
    private val now: () -> Long,
    private val settle: Duration = SETTLE
) {
    private var painted: Boolean? = null
    private var reported: Boolean? = null
    private var flipSeen = false
    private val sources = LinkedHashSet<ThemeSource>()
    private var pending: Job? = null

    fun start() {
        painted = isDark()
    }

    fun onConfigurationChanged(dark: Boolean, source: ThemeSource) {
        reported = dark
        if (dark != painted) flipSeen = true
        schedule(source)
    }

    fun onConfigurationChanged(source: ThemeSource) = schedule(source)

    private fun schedule(source: ThemeSource) {
        sources += source
        pending?.cancel()
        pending = scope.launch {
            delay(settle)
            decide()
        }
    }

    private suspend fun decide() {
        val dark = reported ?: isDark()
        val flipped = painted != null && dark != painted
        val skipped = if (flipSeen) ThemeOutcome.NoFlip else ThemeOutcome.NoChange
        val seen = sources.toSet()
        val at = now()
        reported = null
        flipSeen = false
        sources.clear()
        painted = dark
        val outcome = if (flipped) repainter.repaint() else skipped
        sink.record(ThemeEvent(at, dark, outcome, seen))
    }

    companion object {
        val SETTLE = 750.milliseconds
    }
}
