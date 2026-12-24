package com.anthonyla.paperize.testing

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.AlbumBuffer
import com.anthonyla.paperize.domain.model.BufferedPhoto
import com.anthonyla.paperize.domain.model.DEFAULT_BUFFER_TARGET
import com.anthonyla.paperize.domain.model.NightSettings
import com.anthonyla.paperize.domain.model.PhotoCandidate
import com.anthonyla.paperize.domain.model.PhotoCredit
import com.anthonyla.paperize.domain.model.SavedPhoto
import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.SeasonalStatus
import com.anthonyla.paperize.domain.model.UnmeasuredPhoto
import com.anthonyla.paperize.domain.model.UnsplashQuota
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.defaultSeasonalRules
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.source.UnsplashPhoto
import com.anthonyla.paperize.domain.source.UnsplashSearch
import com.anthonyla.paperize.domain.source.UnsplashSource
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

data class StoredPhoto(val wallpaperId: String, val unsplashId: String?, val uri: String, var glare: Float?, val savedAt: Long = 0L)

fun unsplashPhoto(id: String, color: String? = null) = UnsplashPhoto(
    id = id, rawUrl = "https://images/$id", downloadLocation = "https://api/$id/download", photographer = "Ana",
    photographerUrl = "https://u/ana", photoUrl = "https://u/$id", thumbUrl = "https://thumb/$id", color = color
)

fun candidate(
    id: String,
    albumId: String = "seasonal-a",
    color: String? = null,
    glare: Float? = null,
    fetchedAt: Long = 0L,
    usedCount: Int = 0,
    lastUsedAt: Long? = null
) = PhotoCandidate(
    albumId, id, "https://images/$id", "https://thumb/$id", "Ana", "https://u/ana", "https://u/$id",
    "https://api/$id/download", color, glare, fetchedAt, usedCount, lastUsedAt
)

class InMemorySeasonal : SeasonalRepository {
    private var nextId = 0
    val rules = defaultSeasonalRules { "r${nextId++}" }
    var key: String? = "key"
    var status: SeasonalStatus? = null
    var bufferTarget = DEFAULT_BUFFER_TARGET
    var quota: UnsplashQuota? = null
    var nightSettings = NightSettings()
    var millis: () -> Long = { 0L }
    val photos = mutableMapOf<String, MutableList<StoredPhoto>>()
    val candidates = mutableMapOf<String, MutableMap<String, PhotoCandidate>>()
    val current = mutableMapOf<Pair<String, ScreenType>, String>()
    val added = mutableMapOf<String, MutableList<SavedPhoto>>()
    val albums = mutableListOf<String>()
    val deleted = mutableListOf<String>()
    val removedFiles = mutableListOf<String>()
    val measured = mutableMapOf<String, Float>()
    val shown = mutableListOf<String>()
    private val lastSearch = mutableMapOf<String, Long>()
    private val dailySearch = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val statusFlow = MutableStateFlow<SeasonalStatus?>(null)

    fun rule(query: String) = rules.first { it.query == query }

    fun photosOf(albumId: String): MutableList<StoredPhoto> = photos.getOrPut(albumId) { mutableListOf() }

    fun candidatesOf(albumId: String): MutableMap<String, PhotoCandidate> = candidates.getOrPut(albumId) { linkedMapOf() }

    fun seedLegacy(albumId: String, count: Int) {
        repeat(count) { photosOf(albumId) += StoredPhoto("legacy-$it", "legacy-$it", "content://legacy/$it", 0.5f) }
    }

    fun wallpaper(albumId: String, wallpaperId: String): Wallpaper? = photos[albumId]
        ?.firstOrNull { it.wallpaperId == wallpaperId }
        ?.let { Wallpaper(it.wallpaperId, albumId, uri = it.uri, fileName = it.wallpaperId, dateModified = 0L, glare = it.glare) }

    fun pendingCount(albumId: String) = bufferNow(albumId).pending.size

    private fun bufferNow(albumId: String) = AlbumBuffer(
        candidates[albumId].orEmpty().values.toList(),
        photos[albumId].orEmpty().map { BufferedPhoto(it.wallpaperId, it.unsplashId, it.glare, it.savedAt) },
        current.filterKeys { it.first == albumId }.values.toSet()
    )

    override fun getRules(): Flow<List<SeasonalRule>> = flowOf(rules)
    override suspend fun seedDefaultRulesOnce() = Unit
    override suspend fun saveRule(rule: SeasonalRule) = Unit
    override suspend fun deleteRule(id: String) = Unit
    override suspend fun replaceRules(rules: List<SeasonalRule>) = Unit
    override fun getCredit(wallpaperId: String): Flow<PhotoCredit?> = flowOf(null)
    override fun getUserKey(): Flow<String?> = flowOf(key)
    override suspend fun setUserKey(key: String?) = Unit
    override suspend fun getEffectiveKey(): String? = key
    override fun getStatus(): Flow<SeasonalStatus?> = statusFlow
    override suspend fun setStatus(status: SeasonalStatus) {
        this.status = status
        statusFlow.value = status
    }
    override suspend fun getLastSearchAt(albumId: String): Long = lastSearch[albumId] ?: 0L
    override suspend fun setLastSearchAt(albumId: String, at: Long) {
        lastSearch[albumId] = at
    }
    override suspend fun countPhotos(albumId: String): Int = photos[albumId].orEmpty().size
    override suspend fun getSeasonalAlbumIds(): List<String> = albums.toList()
    override fun photoFile(albumId: String, unsplashId: String) = File("$albumId/$unsplashId.jpg")
    override fun photoUri(file: File) = "content://test/${file.path}"
    override suspend fun addPhotos(rule: SeasonalRule, photos: List<SavedPhoto>) {
        added.getOrPut(rule.albumId) { mutableListOf() } += photos
        photos.forEach {
            photosOf(rule.albumId) += StoredPhoto("w-${it.credit.unsplashId}", it.credit.unsplashId, it.uri, it.glare, millis())
        }
    }
    override suspend fun deleteAlbum(albumId: String) {
        albums.remove(albumId)
        deleted += albumId
    }
    override fun getNightSettings(): Flow<NightSettings> = flowOf(nightSettings)
    override suspend fun setNightSettings(settings: NightSettings) = Unit
    override suspend fun getUnmeasuredPhotos(albumId: String): List<UnmeasuredPhoto> =
        photos[albumId].orEmpty().filter { it.glare == null }.map { UnmeasuredPhoto(it.wallpaperId, it.uri) }
    override suspend fun setGlare(wallpaperId: String, glare: Float) {
        measured[wallpaperId] = glare
        photos.values.flatten().filter { it.wallpaperId == wallpaperId }.forEach { it.glare = glare }
    }
    override suspend fun getBuffer(albumId: String): AlbumBuffer = bufferNow(albumId)
    override suspend fun addCandidates(candidates: List<PhotoCandidate>) {
        candidates.forEach { candidatesOf(it.albumId).putIfAbsent(it.unsplashId, it) }
    }
    override suspend fun forgetCandidates(albumId: String, unsplashIds: List<String>) {
        unsplashIds.forEach { candidatesOf(albumId).remove(it) }
    }
    override suspend fun markShown(albumId: String, unsplashId: String, at: Long) {
        shown += unsplashId
        candidatesOf(albumId).computeIfPresent(unsplashId) { _, it -> it.copy(usedCount = it.usedCount + 1, lastUsedAt = at) }
    }
    override suspend fun setCandidateGlare(albumId: String, unsplashId: String, glare: Float) {
        candidatesOf(albumId).computeIfPresent(unsplashId) { _, it -> it.copy(glare = glare) }
    }
    override suspend fun removePhotos(albumId: String, photos: List<BufferedPhoto>) {
        val ids = photos.map { it.wallpaperId }.toSet()
        photosOf(albumId).removeAll { it.wallpaperId in ids }
        current.entries.removeAll { it.value in ids }
        removedFiles += photos.mapNotNull { it.unsplashId }
    }
    override fun countCandidates(albumId: String): Flow<Int> = flowOf(candidates[albumId].orEmpty().size)
    override fun getDailySearchAt(albumId: String): Flow<Long?> = dailySearch.map { it[albumId] }
    override suspend fun setDailySearchAt(albumId: String, at: Long) {
        dailySearch.value += albumId to at
    }
    override fun getBufferTarget(): Flow<Int> = flowOf(bufferTarget)
    override suspend fun setBufferTarget(target: Int) {
        bufferTarget = target
    }
    override suspend fun getQuota(): UnsplashQuota? = quota
    override suspend fun setQuota(quota: UnsplashQuota) {
        this.quota = quota
    }
}

class FakeUnsplash : UnsplashSource {
    var results: List<UnsplashPhoto> = (0 until 30).map { unsplashPhoto("p$it") }
    var remaining: Int? = null
    var failure: Exception? = null
    var downloadFailure: Exception? = null
    var cancelAtDownload = Int.MAX_VALUE
    var searches = 0
    var pings = 0
    var downloads = 0
    val queries = mutableListOf<String>()
    val pages = mutableListOf<Int>()
    val latest = mutableListOf<Boolean>()
    val downloaded = mutableListOf<String>()

    val calls get() = searches + pings

    override suspend fun searchPortrait(key: String, query: String, perPage: Int, page: Int, latest: Boolean): UnsplashSearch {
        searches++
        queries += query
        pages += page
        this.latest += latest
        failure?.let { throw it }
        remaining = remaining?.minus(1)
        return UnsplashSearch(results.take(perPage), remaining)
    }

    override suspend fun download(url: String, target: File) {
        if (++downloads == cancelAtDownload) throw CancellationException("worker stopped")
        downloadFailure?.let { throw it }
        downloaded += target.nameWithoutExtension
    }

    override suspend fun trackDownload(key: String, downloadLocation: String): Int? {
        pings++
        remaining = remaining?.minus(1)
        return remaining
    }

    fun goOffline() {
        failure = IOException("offline")
        downloadFailure = IOException("offline")
    }
}
