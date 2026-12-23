package com.anthonyla.paperize.domain.source

import java.io.File
import java.io.IOException

data class UnsplashPhoto(
    val id: String,
    val imageUrl: String,
    val downloadLocation: String,
    val photographer: String,
    val photographerUrl: String,
    val photoUrl: String
)

/** [remaining] is the metered API calls left this hour, when Unsplash reports it. */
data class UnsplashSearch(val photos: List<UnsplashPhoto>, val remaining: Int?)

class UnsplashHttpException(val code: Int, val rateLimited: Boolean) : IOException("Unsplash HTTP $code")

interface UnsplashSource {
    /** One metered call. Throws [UnsplashHttpException] or [IOException]. */
    suspend fun searchPortrait(key: String, query: String, perPage: Int): UnsplashSearch

    /** Image CDN fetch; not metered. */
    suspend fun download(url: String, target: File)

    /** One metered call that credits the photographer with a download. */
    suspend fun trackDownload(key: String, downloadLocation: String)
}
