package com.anthonyla.paperize.domain.model

import java.time.LocalDate

const val POOL_FLOOR = 2
const val DEFAULT_BUFFER_TARGET = 2 * POOL_FLOOR
val BUFFER_TARGET_RANGE = DEFAULT_BUFFER_TARGET..10
const val CANDIDATE_CAP = 40
const val SEARCH_PER_PAGE = 30
const val SEARCH_PAGES = 3
const val NIGHT_COLOR_LUMA_MAX = 0.30

private const val HEX_COLOR_LENGTH = 7

data class PhotoCandidate(
    val albumId: String,
    val unsplashId: String,
    val rawUrl: String,
    val thumbUrl: String,
    val creditName: String,
    val creditUrl: String,
    val photoUrl: String,
    val downloadLocation: String,
    val colorHex: String?,
    val glare: Float? = null,
    val fetchedAt: Long,
    val usedCount: Int = 0,
    val lastUsedAt: Long? = null
) {
    val credit: PhotoCredit get() = PhotoCredit(unsplashId, creditName, creditUrl, photoUrl)
}

data class UnsplashQuota(val remaining: Int, val at: Long)

const val QUOTA_WINDOW_MS = 60 * 60 * 1000L

fun UnsplashQuota?.remainingAt(now: Long): Int? = this?.takeIf { now - it.at in 0 until QUOTA_WINDOW_MS }?.remaining

data class BufferedPhoto(val wallpaperId: String, val unsplashId: String?, val glare: Float?, val savedAt: Long = 0L)

data class AlbumBuffer(
    val candidates: List<PhotoCandidate>,
    val photos: List<BufferedPhoto>,
    val currentWallpaperIds: Set<String>
) {
    private val byId = candidates.associateBy { it.unsplashId }

    val downloadedIds: Set<String> = photos.mapNotNullTo(HashSet()) { it.unsplashId }

    val currentIds: Set<String> =
        photos.filter { it.wallpaperId in currentWallpaperIds }.mapNotNullTo(HashSet()) { it.unsplashId }

    val pending: List<BufferedPhoto> = photos.filter { photo ->
        val candidate = byId[photo.unsplashId]
        photo.wallpaperId !in currentWallpaperIds && candidate != null && !candidate.shownSince(photo.savedAt)
    }
}

private fun PhotoCandidate.shownSince(savedAt: Long): Boolean = lastUsedAt?.let { it >= savedAt } ?: false

fun colorLuma(hex: String?): Double? {
    if (hex == null || hex.length != HEX_COLOR_LENGTH || hex[0] != '#') return null
    val rgb = hex.substring(1).toIntOrNull(radix = 16) ?: return null
    return Glare.lumaOf(rgb)
}

private fun PhotoCandidate.nightScore(): Double = glare?.toDouble() ?: colorLuma(colorHex) ?: Double.MAX_VALUE

fun PhotoCandidate.passesNight(): Boolean {
    val measured = glare
    if (measured != null) return measured <= NIGHT_GLARE_MAX
    val luma = colorLuma(colorHex) ?: return true
    return luma <= NIGHT_COLOR_LUMA_MAX
}

fun pickOrder(candidates: List<PhotoCandidate>, night: Boolean, downloaded: Set<String>): List<PhotoCandidate> {
    val pool = if (night) candidates.filter { it.passesNight() }.ifEmpty { candidates } else candidates
    val byRecency = compareBy<PhotoCandidate>({ it.lastUsedAt != null }, { it.lastUsedAt ?: 0L })
        .thenBy { it.unsplashId !in downloaded }
    val tieBreak = if (night) compareBy<PhotoCandidate> { it.nightScore() } else compareByDescending { it.fetchedAt }
    return pool.sortedWith(byRecency.then(tieBreak).thenBy { it.unsplashId })
}

data class PoolStock(val day: Int, val night: Int) {
    val shortOf: Boolean get() = day < POOL_FLOOR || night < POOL_FLOOR
}

fun AlbumBuffer.pendingCandidates(): List<PhotoCandidate> {
    val pendingIds = pending.mapNotNullTo(HashSet()) { it.unsplashId }
    return candidates.filter { it.unsplashId in pendingIds }
}

fun stockOf(photos: List<PhotoCandidate>): PoolStock {
    val night = photos.count { it.passesNight() }
    return PoolStock(day = photos.size - night, night = night)
}

fun refillOrder(buffer: AlbumBuffer, target: Int): List<PhotoCandidate> {
    val waiting = buffer.pendingCandidates()
    val stock = stockOf(waiting)
    if (!stock.shortOf && waiting.size >= target) return emptyList()
    val missing = buffer.candidates.filter { it.unsplashId !in buffer.downloadedIds }
    val nights = pickOrder(missing, night = true, downloaded = emptySet()).filter { it.passesNight() }
        .take((POOL_FLOOR - stock.night).coerceAtLeast(0))
    val days = pickOrder(missing, night = false, downloaded = emptySet()).filterNot { it.passesNight() }
        .take((POOL_FLOOR - stock.day).coerceAtLeast(0))
    val stocking = (nights + days).distinct()
    val topUp = (target - waiting.size - stocking.size).coerceAtLeast(0)
    val rest = pickOrder(missing - stocking.toSet(), night = false, downloaded = emptySet()).take(topUp)
    return stocking + rest
}

fun refillEstimate(buffer: AlbumBuffer, target: Int): Int =
    maxOf(refillOrder(buffer, target).size, target - buffer.pendingCandidates().size)

fun keepOrder(waiting: List<PhotoCandidate>, target: Int): List<PhotoCandidate> {
    val ids = waiting.mapTo(HashSet()) { it.unsplashId }
    val nights = pickOrder(waiting, night = true, downloaded = ids).filter { it.passesNight() }.take(POOL_FLOOR)
    val days = pickOrder(waiting, night = false, downloaded = ids).filterNot { it.passesNight() }.take(POOL_FLOOR)
    val floor = nights + days
    val rest = pickOrder(waiting - floor.toSet(), night = false, downloaded = ids)
    return (floor + rest).take(maxOf(target, floor.size))
}

fun prunable(buffer: AlbumBuffer, target: Int): List<String> {
    if (buffer.candidates.isEmpty()) return emptyList()
    val keep = keepOrder(buffer.pendingCandidates(), target).mapTo(HashSet()) { it.unsplashId }
    return buffer.photos
        .filter { it.wallpaperId !in buffer.currentWallpaperIds && it.unsplashId !in keep }
        .map { it.wallpaperId }
}

fun evictions(candidates: List<PhotoCandidate>, cap: Int, onDisk: Set<String>): List<String> {
    val excess = candidates.size - cap
    if (excess <= 0) return emptyList()
    val (shown, unshown) = candidates.filter { it.unsplashId !in onDisk }.partition { it.usedCount > 0 }
    return (shown.sortedBy { it.lastUsedAt ?: 0L } + unshown.sortedBy { it.fetchedAt })
        .take(excess)
        .map { it.unsplashId }
}

fun searchPage(day: LocalDate): Int = Math.floorMod(day.toEpochDay(), SEARCH_PAGES.toLong()).toInt() + 1

fun isSearchDue(lastSearchDay: LocalDate?, today: LocalDate): Boolean = lastSearchDay != today

fun quotaCovers(remaining: Int?, calls: Int): Boolean = remaining == null || remaining >= calls
