package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.domain.model.AlbumBuffer
import com.anthonyla.paperize.domain.model.BufferedPhoto
import com.anthonyla.paperize.domain.model.NightSettings
import com.anthonyla.paperize.domain.model.PhotoCandidate
import com.anthonyla.paperize.domain.model.PhotoCredit
import com.anthonyla.paperize.domain.model.SavedPhoto
import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.SeasonalStatus
import com.anthonyla.paperize.domain.model.UnmeasuredPhoto
import com.anthonyla.paperize.domain.model.UnsplashQuota
import java.io.File
import kotlinx.coroutines.flow.Flow

interface SeasonalRepository {
    fun getRules(): Flow<List<SeasonalRule>>

    /** Adds the default rules once, on the first run after install or upgrade. */
    suspend fun seedDefaultRulesOnce()

    suspend fun saveRule(rule: SeasonalRule)

    suspend fun deleteRule(id: String)

    suspend fun replaceRules(rules: List<SeasonalRule>)

    fun getCredit(wallpaperId: String): Flow<PhotoCredit?>

    /** The key entered in the app, which wins over the build-time default. */
    fun getUserKey(): Flow<String?>

    suspend fun setUserKey(key: String?)

    /** Null when neither the app nor the build supplies a key. */
    suspend fun getEffectiveKey(): String?

    fun getStatus(): Flow<SeasonalStatus?>

    suspend fun setStatus(status: SeasonalStatus)

    suspend fun getLastSearchAt(albumId: String): Long

    suspend fun setLastSearchAt(albumId: String, at: Long)

    suspend fun countPhotos(albumId: String): Int

    suspend fun getSeasonalAlbumIds(): List<String>

    fun photoFile(albumId: String, unsplashId: String): File

    /** A content URI, because the wallpaper engines only read content URIs. */
    fun photoUri(file: File): String

    /** Creates the rule's album if needed and adds the photos with their credits. */
    suspend fun addPhotos(rule: SeasonalRule, photos: List<SavedPhoto>)

    /** Deletes the album, its wallpapers and its downloaded files. */
    suspend fun deleteAlbum(albumId: String)

    fun getNightSettings(): Flow<NightSettings>

    suspend fun setNightSettings(settings: NightSettings)

    suspend fun getUnmeasuredPhotos(albumId: String): List<UnmeasuredPhoto>

    suspend fun setGlare(wallpaperId: String, glare: Float)

    suspend fun getBuffer(albumId: String): AlbumBuffer

    suspend fun addCandidates(candidates: List<PhotoCandidate>)

    suspend fun forgetCandidates(albumId: String, unsplashIds: List<String>)

    suspend fun markShown(albumId: String, unsplashId: String, at: Long)

    suspend fun setCandidateGlare(albumId: String, unsplashId: String, glare: Float)

    suspend fun removePhotos(albumId: String, photos: List<BufferedPhoto>)

    fun countCandidates(albumId: String): Flow<Int>

    fun getDailySearchAt(albumId: String): Flow<Long?>

    suspend fun setDailySearchAt(albumId: String, at: Long)

    fun getBufferTarget(): Flow<Int>

    suspend fun setBufferTarget(target: Int)

    suspend fun getQuota(): UnsplashQuota?

    suspend fun setQuota(quota: UnsplashQuota)
}
