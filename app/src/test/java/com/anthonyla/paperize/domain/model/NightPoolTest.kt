package com.anthonyla.paperize.domain.model

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NightPoolTest {
    private fun album(vararg glare: Float?) = glare.mapIndexed { index, value -> GlareEntry("p$index", value) }

    @Test fun `night picks photos at or under 0_20 first`() {
        val pool = nightPool(album(0.05f, 0.6f, 0.30f, 0.20f, 0.9f, 0.7f, 0.8f, 0.5f, 0.4f, 0.45f))
        assertEquals(listOf("p0", "p3"), pool)
    }

    @Test fun `with none under 0_20 night falls back to 0_35`() {
        val pool = nightPool(album(0.6f, 0.30f, 0.9f, 0.25f, 0.7f, 0.8f, 0.5f, 0.4f, 0.45f, 0.55f))
        assertEquals(listOf("p1", "p3"), pool)
    }

    @Test fun `with none under 0_35 night keeps the least glaring 40 percent of the album`() {
        val pool = nightPool(album(0.6f, 0.9f, 0.7f, 0.8f, 0.5f, 0.4f, 0.45f, 0.55f, 0.95f, 0.65f))
        assertEquals(setOf("p5", "p6", "p4", "p7"), pool.toSet())
    }

    @Test fun `the pool is capped at 40 percent of the album, lowest glare first`() {
        val pool = nightPool(album(0.10f, 0.02f, 0.15f, 0.01f, 0.20f, 0.05f, 0.12f, 0.03f, 0.18f, 0.04f))
        assertEquals(listOf("p1", "p3", "p7", "p9"), pool)
    }

    @Test fun `photos of unknown glare are never excluded`() {
        val pool = nightPool(album(null, 0.9f, 0.05f, null, 0.8f, 0.7f, 0.6f, 0.5f, 0.4f, 0.03f))
        assertTrue(pool.containsAll(listOf("p0", "p3")))
        assertEquals(listOf("p0", "p2", "p3", "p9"), pool)
    }

    @Test fun `an album of only unknown glare keeps every photo at night`() {
        assertEquals(listOf("p0", "p1", "p2"), nightPool(album(null, null, null)))
    }

    @Test fun `a single night-friendly photo is kept alone rather than widening to glaring ones`() {
        assertEquals(listOf("p0"), nightPool(album(0.05f, 0.30f, 0.9f, 0.8f, 0.7f, 0.6f, 0.5f, 0.4f, 0.45f, 0.55f)))
        assertEquals(listOf("p0"), nightPool(album(0.0f, 0.85f)))
    }

    @Test fun `the 40 percent cap never empties a small album or cuts it to one photo`() {
        assertEquals(listOf("p0", "p1"), nightPool(album(0.10f, 0.05f)))
        assertEquals(listOf("p0", "p1"), nightPool(album(0.9f, 0.8f)))
        assertEquals(listOf("p0"), nightPool(album(0.9f)))
        assertEquals(emptyList<String>(), nightPool(emptyList()))
    }

    @Test fun `in order the night rotation continues after the current photo`() {
        val order = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf("d", "a"), nightRotation(order, setOf("a", "d"), currentId = "c", shuffle = false, random = Random(1)))
        assertEquals(listOf("a", "d"), nightRotation(order, setOf("a", "d"), currentId = "d", shuffle = false, random = Random(1)))
        assertEquals(listOf("a", "d"), nightRotation(order, setOf("a", "d"), currentId = null, shuffle = false, random = Random(1)))
    }

    @Test fun `shuffled the night rotation tries the current photo last`() {
        val order = listOf("a", "b", "c", "d")
        val rotation = nightRotation(order, setOf("a", "b", "c"), currentId = "b", shuffle = true, random = Random(3))
        assertEquals(setOf("a", "b", "c"), rotation.toSet())
        assertEquals("b", rotation.last())
    }
}
