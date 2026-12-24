package com.anthonyla.paperize.domain.model

import com.anthonyla.paperize.testing.candidate
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BufferTest {
    private fun bufferOf(candidates: List<PhotoCandidate>, onDisk: List<String>, current: Set<String> = emptySet()) =
        AlbumBuffer(candidates, onDisk.map { BufferedPhoto("w-$it", it, null) }, current.map { "w-$it" }.toSet())

    private fun day(id: String, fetchedAt: Long = 0) = candidate(id, color = "#F0F0F0", fetchedAt = fetchedAt)
    private fun night(id: String, fetchedAt: Long = 0) = candidate(id, color = "#101010", fetchedAt = fetchedAt)
    private val mixed = (0 until 6).map { day("d$it", it.toLong()) } + (0 until 6).map { night("n$it", it.toLong()) }

    @Test fun `the default buffer holds two day and two night photos`() {
        assertEquals(4, DEFAULT_BUFFER_TARGET)
        assertTrue(BUFFER_TARGET_RANGE.first >= 2 * POOL_FLOOR)
        val order = refillOrder(bufferOf(mixed, emptyList()), DEFAULT_BUFFER_TARGET)
        assertEquals(PoolStock(day = 2, night = 2), stockOf(order))
    }

    @Test fun `showing a night photo refills the night pool, not the day pool`() {
        val buffer = bufferOf(mixed, onDisk = listOf("d5", "d4", "n5", "n4"), current = setOf("n5"))
        val order = refillOrder(buffer, DEFAULT_BUFFER_TARGET)
        assertEquals(PoolStock(day = 0, night = 1), stockOf(order))
    }

    @Test fun `a stocked buffer at its target downloads nothing`() {
        val buffer = bufferOf(mixed, onDisk = listOf("d5", "d4", "n5", "n4"))
        assertEquals(emptyList<PhotoCandidate>(), refillOrder(buffer, DEFAULT_BUFFER_TARGET))
    }

    @Test fun `a full buffer of day photos still fetches two night photos`() {
        val buffer = bufferOf(mixed, onDisk = listOf("d5", "d4", "d3", "d2"))
        assertEquals(PoolStock(day = 0, night = 2), stockOf(refillOrder(buffer, DEFAULT_BUFFER_TARGET)))
    }

    @Test fun `a pool with nothing left to fetch is topped up from the other and the refill ends`() {
        val onlyDay = (0 until 6).map { day("d$it", it.toLong()) }
        val first = refillOrder(bufferOf(onlyDay, emptyList()), DEFAULT_BUFFER_TARGET)
        assertEquals(DEFAULT_BUFFER_TARGET, first.size)
        val stocked = bufferOf(onlyDay, onDisk = first.map { it.unsplashId })
        assertEquals(emptyList<PhotoCandidate>(), refillOrder(stocked, DEFAULT_BUFFER_TARGET))
    }

    @Test fun `a larger target tops up past the two pools`() {
        val order = refillOrder(bufferOf(mixed, emptyList()), 6)
        assertEquals(6, order.size)
        assertTrue(stockOf(order).day >= POOL_FLOOR && stockOf(order).night >= POOL_FLOOR)
    }

    @Test fun `a refill downloads only photos not yet on disk`() {
        val candidates = (0 until 6).map { candidate("c$it", fetchedAt = it.toLong()) }
        val buffer = bufferOf(candidates, onDisk = listOf("c5"))
        val order = refillOrder(buffer, 4).map { it.unsplashId }
        assertEquals(3, order.size)
        assertFalse("c5" in order)
    }

    @Test fun `a refill fetches dark photos when nothing waiting suits the night`() {
        val candidates = listOf(
            candidate("bright", color = "#F0F0F0", fetchedAt = 9),
            candidate("dark", color = "#101010", fetchedAt = 1)
        )
        assertEquals(listOf("dark", "bright"), refillOrder(bufferOf(candidates, emptyList()), 2).map { it.unsplashId })
    }

    @Test fun `the next photo is the least recently shown, never-shown first`() {
        val candidates = listOf(
            candidate("old", usedCount = 1, lastUsedAt = 100),
            candidate("older", usedCount = 2, lastUsedAt = 50),
            candidate("fresh", fetchedAt = 10)
        )
        assertEquals(listOf("fresh", "older", "old"), pickOrder(candidates, night = false, downloaded = emptySet()).map { it.unsplashId })
    }

    @Test fun `among equally fresh photos one already on disk goes first`() {
        val candidates = listOf(candidate("remote", fetchedAt = 5), candidate("local", fetchedAt = 1))
        assertEquals("local", pickOrder(candidates, night = false, downloaded = setOf("local")).first().unsplashId)
    }

    @Test fun `at night bright colours are filtered out and the rest ordered darkest first`() {
        val candidates = listOf(
            candidate("snow", color = "#F2F4F7"),
            candidate("dusk", color = "#3A3F59"),
            candidate("night", color = "#0C0C0D"),
            candidate("ember", color = "#402010")
        )
        val order = pickOrder(candidates, night = true, downloaded = emptySet()).map { it.unsplashId }
        assertEquals(listOf("night", "ember", "dusk"), order)
    }

    @Test fun `at night a measured glare overrides the colour`() {
        val candidates = listOf(
            candidate("dark-but-glaring", color = "#0A0A0A", glare = 0.6f),
            candidate("ok", color = "#303030")
        )
        assertEquals(listOf("ok"), pickOrder(candidates, night = true, downloaded = emptySet()).map { it.unsplashId })
    }

    @Test fun `with no night-friendly photo the night falls back to the darkest of all`() {
        val candidates = listOf(candidate("snow", color = "#FFFFFF"), candidate("grey", color = "#B0B0B0"))
        assertEquals(listOf("grey", "snow"), pickOrder(candidates, night = true, downloaded = emptySet()).map { it.unsplashId })
    }

    @Test fun `eviction forgets shown photos first and keeps unshown ones`() {
        val shown = (0 until 5).map { candidate("s$it", usedCount = 1, lastUsedAt = it.toLong(), fetchedAt = 0) }
        val unshown = (0 until 40).map { candidate("u$it", fetchedAt = 100L + it) }
        val evicted = evictions(shown + unshown, CANDIDATE_CAP, onDisk = setOf("s0"))
        assertEquals(listOf("s1", "s2", "s3", "s4", "u0"), evicted)
    }

    @Test fun `eviction never forgets a photo on disk and does nothing under the cap`() {
        val all = (0 until 41).map { candidate("c$it", usedCount = 1, lastUsedAt = it.toLong()) }
        assertEquals(listOf("c1"), evictions(all, CANDIDATE_CAP, onDisk = setOf("c0")))
        assertEquals(emptyList<String>(), evictions(all.take(40), CANDIDATE_CAP, onDisk = emptySet()))
    }

    @Test fun `pruning keeps the photos on screen and the buffer, and drops photos saved before the buffer`() {
        val candidates = (0 until 6).map { day("c$it", it.toLong()) }
        val buffer = AlbumBuffer(
            candidates,
            (0 until 6).map { BufferedPhoto("w-c$it", "c$it", null) } + BufferedPhoto("legacy", "old", 0.1f),
            setOf("w-c0")
        )
        val doomed = prunable(buffer, target = 4)
        assertEquals(listOf("w-c1", "legacy"), doomed)
    }

    @Test fun `pruning keeps two of each pool even when the day pool is newer`() {
        val onDisk = listOf("d5", "d4", "d3", "d2", "n1", "n0")
        val doomed = prunable(bufferOf(mixed, onDisk), target = 4)
        assertEquals(listOf("w-d3", "w-d2"), doomed)
    }

    @Test fun `an album without candidates is never pruned`() {
        val buffer = AlbumBuffer(emptyList(), (0 until 30).map { BufferedPhoto("w$it", "p$it", null) }, emptySet())
        assertEquals(emptyList<String>(), prunable(buffer, target = 4))
    }

    @Test fun `the search page rotates through the first three pages day by day`() {
        val day = LocalDate.of(2026, 12, 24)
        val pages = (0L until 6L).map { searchPage(day.plusDays(it)) }
        assertEquals(setOf(1, 2, 3), pages.toSet())
        assertEquals(pages.take(3), pages.drop(3))
        assertTrue(pages.zipWithNext().all { (a, b) -> a != b })
    }

    @Test fun `a search is due once per local calendar day`() {
        val today = LocalDate.of(2026, 12, 24)
        assertTrue(isSearchDue(null, today))
        assertTrue(isSearchDue(today.minusDays(1), today))
        assertFalse(isSearchDue(today, today))
    }

    @Test fun `the quota guard counts the search and its downloads`() {
        assertTrue(quotaCovers(null, 5))
        assertTrue(quotaCovers(5, 5))
        assertFalse(quotaCovers(4, 5))
        assertNull(UnsplashQuota(3, at = 0).remainingAt(QUOTA_WINDOW_MS))
        assertEquals(3, UnsplashQuota(3, at = 0).remainingAt(QUOTA_WINDOW_MS - 1))
    }

    @Test fun `colour luma uses the glare weights and rejects malformed colours`() {
        assertEquals(1.0, colorLuma("#FFFFFF")!!, 1e-9)
        assertEquals(0.0, colorLuma("#000000")!!, 1e-9)
        assertEquals(0.7152, colorLuma("#00FF00")!!, 1e-9)
        assertNull(colorLuma("FFFFFF"))
        assertNull(colorLuma("#GGGGGG"))
        assertNull(colorLuma(null))
    }
}
