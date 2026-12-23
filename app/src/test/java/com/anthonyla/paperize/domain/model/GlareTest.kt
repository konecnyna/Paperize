package com.anthonyla.paperize.domain.model

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlareTest {
    private val width = 160
    private val height = 107

    private fun image(paint: (x: Int, y: Int) -> Int) = IntArray(width * height) { paint(it % width, it / width) }

    @Test fun `a pure white image glares fully`() {
        assertEquals(1f, Glare.of(image { _, _ -> 0xFFFFFFFF.toInt() }), 1e-6f)
    }

    @Test fun `a near-black image does not glare`() {
        assertEquals(0f, Glare.of(image { _, _ -> 0xFF0A0A0A.toInt() }), 0f)
    }

    @Test fun `soft warm lights on a dark tree stay night-friendly`() {
        val random = Random(7)
        val tree = image { _, _ ->
            when (random.nextInt(100)) {
                0 -> 0xFFFFF5D0.toInt()
                in 1..3 -> 0xFFFFE0A0.toInt()
                else -> 0xFF1A120A.toInt()
            }
        }
        val glare = Glare.of(tree)
        assertTrue("glare $glare", glare <= NIGHT_GLARE_MAX)
        assertTrue("glare $glare", glare > 0f)
    }

    @Test fun `a bright snowfield glares even with a dark band of trees`() {
        val snow = image { _, y -> if (y < height / 5) 0xFF202820.toInt() else 0xFFF4F6FA.toInt() }
        assertTrue(Glare.of(snow) > NIGHT_GLARE_FALLBACK_MAX)
    }

    @Test fun `luma weighs sRGB channels by BT 709`() {
        assertEquals(0.7152, Glare.lumaOf(0xFF00FF00.toInt()), 1e-9)
        assertEquals(0.2126, Glare.lumaOf(0xFFFF0000.toInt()), 1e-9)
        assertEquals(0.0722, Glare.lumaOf(0xFF0000FF.toInt()), 1e-9)
    }

    @Test fun `buckets split at the night thresholds and unknown has none`() {
        assertEquals(GlareBucket.NIGHT, glareBucket(0.20f))
        assertEquals(GlareBucket.BOTH, glareBucket(0.21f))
        assertEquals(GlareBucket.BOTH, glareBucket(0.35f))
        assertEquals(GlareBucket.DAY, glareBucket(0.36f))
        assertNull(glareBucket(null))
    }
}
