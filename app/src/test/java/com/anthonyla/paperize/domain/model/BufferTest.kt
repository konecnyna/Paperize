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

    @Test fun `the buffer refills only when it drops below two, and back up to the target`() {
        val target = DEFAULT_BUFFER_TARGET
        assertEquals(listOf(0, 0, 0, 3), listOf(4, 3, 2, 1).map { refillCount(it, target) })
        assertEquals(4, refillCount(0, target))
    }

    @Test fun `a refill never takes the buffer above its target`() {
        for (target in BUFFER_TARGET_RANGE) {
            for (pending in 0..12) assertTrue(pending + refillCount(pending, target) <= maxOf(pending, target))
        }
    }

    @Test fun `a refill downloads only photos not yet on disk`() {
        val candidates = (0 until 6).map { candidate("c$it", fetchedAt = it.toLong()) }
        val buffer = bufferOf(candidates, onDisk = listOf("c5"))
        val order = refillOrder(buffer, 3).map { it.unsplashId }
        assertEquals(3, order.size)
        assertFalse("c5" in order)
    }

    @Test fun `a refill fetches a dark photo first when nothing waiting suits the night`() {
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
        val candidates = (0 until 6).map { candidate("c$it", fetchedAt = it.toLong()) }
        val buffer = AlbumBuffer(
            candidates,
            (0 until 6).map { BufferedPhoto("w-c$it", "c$it", null) } + BufferedPhoto("legacy", "old", 0.1f),
            setOf("w-c0")
        )
        val doomed = prunable(buffer, target = 4)
        assertEquals(listOf("w-c1", "legacy"), doomed)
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
