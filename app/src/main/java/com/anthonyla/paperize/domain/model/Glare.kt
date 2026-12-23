package com.anthonyla.paperize.domain.model

import kotlin.math.ceil
import kotlin.random.Random

const val NIGHT_GLARE_MAX = 0.20f
const val NIGHT_GLARE_FALLBACK_MAX = 0.35f
const val GLARE_THUMBNAIL_MAX_SIDE = 160

private const val LUMA_RED = 0.2126
private const val LUMA_GREEN = 0.7152
private const val LUMA_BLUE = 0.0722
private const val GLARING_LUMA = 0.90
private const val GLARE_PERCENTILE = 0.95
private const val P95_FLOOR = 0.6
private const val P95_SPAN = 0.4
private const val SHARE_WEIGHT = 0.6
private const val P95_WEIGHT = 0.4

object Glare {
    fun of(argbPixels: IntArray): Float {
        if (argbPixels.isEmpty()) return 0f
        val lumas = DoubleArray(argbPixels.size) { lumaOf(argbPixels[it]) }
        val glaringShare = lumas.count { it > GLARING_LUMA }.toDouble() / lumas.size
        lumas.sort()
        val p95 = lumas[(ceil(GLARE_PERCENTILE * lumas.size).toInt() - 1).coerceIn(lumas.indices)]
        val highlights = maxOf(0.0, (p95 - P95_FLOOR) / P95_SPAN)
        return (SHARE_WEIGHT * glaringShare + P95_WEIGHT * highlights).toFloat()
    }

    fun lumaOf(argb: Int): Double {
        val r = ((argb shr 16) and 0xFF) / 255.0
        val g = ((argb shr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        return LUMA_RED * r + LUMA_GREEN * g + LUMA_BLUE * b
    }
}

enum class GlareBucket { NIGHT, BOTH, DAY }

fun glareBucket(glare: Float?): GlareBucket? = when {
    glare == null -> null
    glare <= NIGHT_GLARE_MAX -> GlareBucket.NIGHT
    glare <= NIGHT_GLARE_FALLBACK_MAX -> GlareBucket.BOTH
    else -> GlareBucket.DAY
}

data class GlareEntry(val id: String, val glare: Float?)

private const val NIGHT_POOL_SHARE = 0.4
private const val MIN_NIGHT_POOL = 2

fun nightPool(album: List<GlareEntry>): List<String> {
    val unknown = album.filter { it.glare == null }
    val measured = album.filter { it.glare != null }
    val tier = listOf(NIGHT_GLARE_MAX, NIGHT_GLARE_FALLBACK_MAX)
        .map { max -> measured.filter { it.glare!! <= max } }
        .firstOrNull { it.isNotEmpty() }
        ?: measured
    val cap = maxOf(minOf(MIN_NIGHT_POOL, tier.size), ceil(NIGHT_POOL_SHARE * album.size).toInt())
    val darkest = tier.sortedBy { it.glare }.take(cap).mapTo(HashSet()) { it.id }
    val unknownIds = unknown.mapTo(HashSet()) { it.id }
    return album.map { it.id }.filter { it in darkest || it in unknownIds }
}

fun nightRotation(
    albumOrder: List<String>,
    pool: Collection<String>,
    currentId: String?,
    shuffle: Boolean,
    random: Random
): List<String> {
    val members = pool.toHashSet()
    if (shuffle) {
        val (current, others) = albumOrder.filter { it in members }.partition { it == currentId }
        return others.shuffled(random) + current
    }
    val start = albumOrder.indexOf(currentId) + 1
    return (albumOrder.drop(start) + albumOrder.take(start)).filter { it in members }
}
