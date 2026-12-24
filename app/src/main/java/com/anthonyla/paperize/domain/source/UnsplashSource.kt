package com.anthonyla.paperize.domain.source

import java.io.File
import java.io.IOException

data class UnsplashPhoto(
    val id: String,
    val rawUrl: String,
    val downloadLocation: String,
    val photographer: String,
    val photographerUrl: String,
    val photoUrl: String,
    val thumbUrl: String = rawUrl,
    val color: String? = null
)

fun screenImageUrl(rawUrl: String): String {
    val separator = if ('?' in rawUrl) '&' else '?'
    return "$rawUrl${separator}fm=jpg&q=85&w=2000&fit=max"
}

/** [remaining] is the metered API calls left this hour, when Unsplash reports it. */
data class UnsplashSearch(val photos: List<UnsplashPhoto>, val remaining: Int?)

class UnsplashHttpException(val code: Int, val rateLimited: Boolean) : IOException("Unsplash HTTP $code")

interface UnsplashSource {
    /** One metered call. Throws [UnsplashHttpException] or [IOException]. */
    suspend fun searchPortrait(key: String, query: String, perPage: Int, page: Int = 1, latest: Boolean = false): UnsplashSearch

    /** Image CDN fetch; not metered. */
    suspend fun download(url: String, target: File)

    /** One metered call that credits the photographer with a download; returns the calls left this hour. */
    suspend fun trackDownload(key: String, downloadLocation: String): Int?
}
