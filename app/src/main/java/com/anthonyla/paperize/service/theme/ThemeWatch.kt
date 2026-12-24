package com.anthonyla.paperize.service.theme

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

fun interface ThemeRepainter {
    suspend fun repaint()
}

class ThemeWatch(
    private val scope: CoroutineScope,
    private val isDark: () -> Boolean,
    private val repainter: ThemeRepainter,
    private val settle: Duration = SETTLE
) {
    private var painted: Boolean? = null
    private var pending: Job? = null

    fun start() {
        painted = isDark()
    }

    fun onConfigurationChanged() {
        pending?.cancel()
        pending = scope.launch {
            delay(settle)
            val dark = isDark()
            if (painted == null || dark == painted) {
                painted = dark
                return@launch
            }
            painted = dark
            repainter.repaint()
        }
    }

    companion object {
        val SETTLE = 750.milliseconds
    }
}
