package com.anthonyla.paperize.service.wallpaper

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.testWallpaper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WallpaperPreparerTest {

    private val repository = mockk<WallpaperRepository>(relaxed = true)
    private val renderer = mockk<WallpaperRenderer>()
    private val useCase = WallpaperPreparer(
        wallpaperRepository = repository,
        renderer = renderer
    )

    @Test
    fun `a night pick renders a low-glare photo without touching the queue`() = runTest {
        val tree = testWallpaper("tree", "seasonal-x")
        val bitmap = mockk<android.graphics.Bitmap>()
        val atNight = WallpaperPreparer(repository, renderer, nightOf(listOf(tree)))
        coEvery { renderer.render(tree, StaticScreen.HOME, any()) } returns bitmap

        val prepared = atNight("seasonal-x", StaticScreen.HOME, ScheduleSettings(shuffleEnabled = true))
        atNight.complete(prepared, StaticScreen.HOME)
        atNight.restore(prepared)

        assertEquals(tree, prepared.wallpaper)
        coVerify { repository.setCurrentWallpaper("seasonal-x", ScreenType.HOME, "tree") }
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any(), any()) }
        coVerify(exactly = 0) { repository.removeWallpaperFromQueue(any(), any(), any(), any()) }
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
    }

    @Test
    fun `by day the queue decides exactly as before`() = runTest {
        val next = testWallpaper("next", "seasonal-x")
        val bitmap = mockk<android.graphics.Bitmap>()
        val byDay = WallpaperPreparer(repository, renderer, nightOf(null))
        coEvery { repository.getAndDequeueWallpaper("seasonal-x", ScreenType.HOME, false) } returns next
        coEvery { renderer.render(next, StaticScreen.HOME, any()) } returns bitmap

        assertEquals(next, byDay("seasonal-x", StaticScreen.HOME, ScheduleSettings()).wallpaper)
    }

    @Test
    fun `unreadable night photos fall back to the queue`() = runTest {
        val broken = testWallpaper("broken", "seasonal-x")
        val next = testWallpaper("next", "seasonal-x")
        val bitmap = mockk<android.graphics.Bitmap>()
        val atNight = WallpaperPreparer(repository, renderer, nightOf(listOf(broken)))
        coEvery { renderer.render(broken, any(), any()) } returns null
        coEvery { repository.getAndDequeueWallpaper("seasonal-x", ScreenType.HOME, false) } returns next
        coEvery { renderer.render(next, StaticScreen.HOME, any()) } returns bitmap

        val prepared = atNight("seasonal-x", StaticScreen.HOME, ScheduleSettings())

        assertEquals(next, prepared.wallpaper)
        assertEquals(true, prepared.dequeued)
    }

    @Test
    fun `the live wallpaper records a night pick so the next one moves on`() = runTest {
        val tree = testWallpaper("tree", "seasonal-x")
        val atNight = WallpaperPreparer(repository, renderer, nightOf(listOf(tree)))

        val opened = atNight.openNext("seasonal-x", ScreenType.LIVE, shuffle = false) { it.id }

        assertEquals("tree", opened)
        coVerify { repository.setCurrentWallpaper("seasonal-x", ScreenType.LIVE, "tree") }
        coVerify(exactly = 0) { repository.getAndDequeueWallpaper(any(), any(), any()) }
    }

    private fun nightOf(candidates: List<com.anthonyla.paperize.domain.model.Wallpaper>?) = object : SeasonalNight {
        override suspend fun candidates(albumId: String, screenType: ScreenType, shuffle: Boolean) = candidates
        override suspend fun keepsOriginalLook(albumId: String?) = false
    }

    @Test
    fun `start sequence here is ignored while shuffling`() = runTest {
        useCase.completeSpecific("album", StaticScreen.HOME, "picked", shuffle = true, startSequenceHere = true)

        coVerify(exactly = 0) { repository.startSequenceAfter(any(), any(), any()) }
        coVerify { repository.removeWallpaperFromQueue("album", ScreenType.HOME, "picked", true) }
    }

    @Test
    fun `cancelling restores the whole queue in its original order`() = runTest {
        val rendering = CompletableDeferred<Unit>()
        val images = List(4) { testWallpaper("$it", "album") }
        val queue = ArrayDeque(images)
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } answers { queue.removeFirst() }
        coEvery { renderer.render(any(), StaticScreen.HOME, any()) } returns null
        coEvery { renderer.render(images[2], StaticScreen.HOME, any()) } coAnswers {
            rendering.complete(Unit)
            awaitCancellation()
        }
        coEvery { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, any()) } coAnswers {
            yield()
            queue.addFirst(images[thirdArg<String>().toInt()])
        }

        val change = launch { useCase("album", StaticScreen.HOME, ScheduleSettings()) }
        rendering.await()
        change.cancelAndJoin()

        assertEquals(images, queue)
    }

    @Test
    fun lookupFailureRestoresPreviouslyDequeuedImages() = runTest {
        val image = testWallpaper("first", "album")
        val failure = IOException("Lookup failed")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, false) } returns image andThenThrows failure

        val result = runCatching { useCase.dequeueReadable("album", ScreenType.HOME, false) { null } }

        assertEquals(failure, result.exceptionOrNull())
        coVerify(exactly = 1) { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, image.id) }
    }

    @Test
    fun `failing to restore one unreadable item does not lose the others`() = runTest {
        val images = List(MAX_WALLPAPER_LOAD_RETRIES) { testWallpaper("$it", "album") }
        val restored = mutableListOf<String>()
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returnsMany images
        coEvery { repository.restoreWallpaperToQueueFront("album", ScreenType.HOME, capture(restored)) } throws
            IllegalStateException("Restore failed") andThen Unit

        assertNull(useCase.dequeueReadable("album", ScreenType.HOME, shuffle = false) { null })

        assertEquals(images.map { it.id }.reversed(), restored)
    }

    @Test
    fun `item whose rendering fails is skipped and logged`() = runTest {
        val error = IllegalStateException("Effects failed")
        val broken = testWallpaper("broken", "album")
        val readable = testWallpaper("readable", "album")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returnsMany listOf(broken, readable)
        coEvery { renderer.render(broken, StaticScreen.HOME, any()) } throws error
        coEvery { renderer.render(readable, StaticScreen.HOME, any()) } returns mockk()
        mockkStatic(Log::class) {
            assertEquals("readable", useCase("album", StaticScreen.HOME, ScheduleSettings()).wallpaper.id)
            verify { Log.e(any(), any(), error) }
        }
    }

    @Test
    fun `unreadable single image album is not reported as empty`() = runTest {
        val wallpaper = testWallpaper("image", "album")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returns wallpaper
        coEvery { renderer.render(wallpaper, StaticScreen.HOME, any()) } returns null

        val failure = runCatching { useCase("album", StaticScreen.HOME, ScheduleSettings()) }.exceptionOrNull()
        // CancellationException is an IllegalStateException too
        assertEquals(IllegalStateException::class.java, failure?.javaClass)
        coVerify(exactly = MAX_WALLPAPER_LOAD_RETRIES) { renderer.render(wallpaper, StaticScreen.HOME, any()) }
    }

    @Test
    fun `unreadable items before a readable one stay skipped`() = runTest {
        val readable = testWallpaper("readable", "album")
        coEvery { repository.getAndDequeueWallpaper("album", ScreenType.HOME, any()) } returnsMany
            listOf(testWallpaper("gone", "album"), readable)

        val opened = useCase.dequeueReadable("album", ScreenType.HOME, shuffle = false) { candidate -> candidate.takeIf { it == readable } }

        assertEquals(readable, opened)
        coVerify(exactly = 0) { repository.restoreWallpaperToQueueFront(any(), any(), any()) }
    }
}
