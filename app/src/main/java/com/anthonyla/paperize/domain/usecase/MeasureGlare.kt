package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.source.GlareMeter
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val PARALLEL_MEASUREMENTS = 4

internal suspend fun GlareMeter.tag(
    wallpapers: List<Wallpaper>,
    onMeasured: (measured: Int, total: Int) -> Unit = { _, _ -> }
): List<Wallpaper> = coroutineScope {
    val measured = AtomicInteger()
    val permits = Semaphore(PARALLEL_MEASUREMENTS)
    wallpapers.map { wallpaper ->
        async {
            permits.withPermit { wallpaper.copy(glare = measure(wallpaper.uri)) }
                .also { onMeasured(measured.incrementAndGet(), wallpapers.size) }
        }
    }.awaitAll()
}
