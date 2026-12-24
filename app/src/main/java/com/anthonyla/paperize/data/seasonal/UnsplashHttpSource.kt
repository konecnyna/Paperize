package com.anthonyla.paperize.data.seasonal

import com.anthonyla.paperize.domain.source.UnsplashHttpException
import com.anthonyla.paperize.domain.source.UnsplashPhoto
import com.anthonyla.paperize.domain.source.UnsplashSearch
import com.anthonyla.paperize.domain.source.UnsplashSource
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json

class UnsplashHttpSource @Inject constructor() : UnsplashSource {

    override suspend fun searchPortrait(key: String, query: String, perPage: Int, page: Int, latest: Boolean): UnsplashSearch =
        withContext(Dispatchers.IO) {
            val q = URLEncoder.encode(query, "UTF-8")
            val order = if (latest) "&order_by=latest" else ""
            val url = "$API/search/photos?query=$q&orientation=portrait&per_page=$perPage&page=$page$order"
            open(url, key).withResponse { connection ->
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                UnsplashSearch(
                    photos = parseSearch(body),
                    remaining = connection.getHeaderField(RATE_LIMIT_REMAINING)?.toIntOrNull()
                )
            }
        }

    override suspend fun download(url: String, target: File) = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val partial = File(target.path + ".part")
        open(url, key = null).withResponse { connection ->
            connection.inputStream.use { input -> partial.outputStream().use { input.copyTo(it) } }
        }
        check(partial.renameTo(target)) { "Could not save ${target.name}" }
    }

    override suspend fun trackDownload(key: String, downloadLocation: String): Int? = withContext(Dispatchers.IO) {
        open(downloadLocation, key).withResponse { connection ->
            connection.inputStream.close()
            connection.getHeaderField(RATE_LIMIT_REMAINING)?.toIntOrNull()
        }
    }

    private fun open(url: String, key: String?): HttpURLConnection =
        (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept-Version", "v1")
            if (key != null) setRequestProperty("Authorization", "Client-ID $key")
        }

    private inline fun <T> HttpURLConnection.withResponse(block: (HttpURLConnection) -> T): T = try {
        val code = responseCode
        if (code !in 200..299) {
            val rateLimited = code == 429 || (code == 403 && getHeaderField(RATE_LIMIT_REMAINING) == "0")
            throw UnsplashHttpException(code, rateLimited)
        }
        block(this)
    } finally {
        disconnect()
    }

    private companion object {
        const val API = "https://api.unsplash.com"
        const val RATE_LIMIT_REMAINING = "X-Ratelimit-Remaining"
        const val TIMEOUT_MS = 20_000
    }
}

private val json = Json { ignoreUnknownKeys = true }

internal fun parseSearch(body: String): List<UnsplashPhoto> =
    json.decodeFromString<SearchResponse>(body).results.map { photo ->
        UnsplashPhoto(
            id = photo.id,
            rawUrl = photo.urls.raw,
            downloadLocation = photo.links.downloadLocation,
            photographer = photo.user.name,
            photographerUrl = photo.user.links.html,
            photoUrl = photo.links.html,
            thumbUrl = photo.urls.thumb ?: photo.urls.raw,
            color = photo.color
        )
    }

@Serializable
private data class SearchResponse(val results: List<PhotoJson>)

@Serializable
private data class PhotoJson(
    val id: String,
    val urls: UrlsJson,
    val links: PhotoLinksJson,
    val user: UserJson,
    val color: String? = null
)

@Serializable
private data class UrlsJson(val raw: String, val thumb: String? = null)

@Serializable
private data class PhotoLinksJson(val html: String, @SerialName("download_location") val downloadLocation: String)

@Serializable
private data class UserJson(val name: String, val links: UserLinksJson)

@Serializable
private data class UserLinksJson(val html: String)
