package com.anthonyla.paperize.data.seasonal

import android.content.Context
import androidx.core.content.FileProvider
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.withTransaction
import com.anthonyla.paperize.BuildConfig
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.entities.PhotoCreditEntity
import com.anthonyla.paperize.data.database.entities.SeasonalRuleEntity
import com.anthonyla.paperize.domain.model.NIGHT_GLARE_MAX
import com.anthonyla.paperize.domain.model.NightSettings
import com.anthonyla.paperize.domain.model.NightWindow
import com.anthonyla.paperize.domain.model.PhotoCredit
import com.anthonyla.paperize.domain.model.SEASONAL_ALBUM_PREFIX
import com.anthonyla.paperize.domain.model.SavedPhoto
import com.anthonyla.paperize.domain.model.SeasonalOutcome
import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.SeasonalStatus
import com.anthonyla.paperize.domain.model.UnmeasuredPhoto
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.defaultSeasonalRules
import com.anthonyla.paperize.domain.model.parseRuleDay
import com.anthonyla.paperize.domain.model.toRuleText
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.di.SeasonalStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.LocalTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val SEEDED = booleanPreferencesKey("seeded")
private val USER_KEY = stringPreferencesKey("unsplash_key")
private val STATUS_OUTCOME = stringPreferencesKey("status_outcome")
private val STATUS_QUERY = stringPreferencesKey("status_query")
private val STATUS_HTTP_CODE = intPreferencesKey("status_http_code")
private val STATUS_AT = longPreferencesKey("status_at")

private val NIGHT_AWARE = booleanPreferencesKey("night_aware")
private val NIGHT_START_MINUTE = intPreferencesKey("night_start_minute")
private val NIGHT_END_MINUTE = intPreferencesKey("night_end_minute")
private val KEEP_SEASONAL_UNALTERED = booleanPreferencesKey("keep_seasonal_unaltered")

private fun lastSearchKey(albumId: String) = longPreferencesKey("last_search_$albumId")

private fun nightTopUpKey(albumId: String) = booleanPreferencesKey("night_top_up_$albumId")

@Singleton
class SeasonalRepositoryImpl @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val database: PaperizeDatabase,
    private val albumRepository: AlbumRepository,
    @param:SeasonalStore private val store: DataStore<Preferences>
) : SeasonalRepository {
    private val dao = database.seasonalDao()
    private val photosDir = File(context.filesDir, PHOTOS_DIR)
    private val seedMutex = Mutex()

    override fun getRules(): Flow<List<SeasonalRule>> =
        dao.getRules().map { rules -> rules.map { it.toDomain() } }

    override suspend fun seedDefaultRulesOnce() = seedMutex.withLock {
        if (store.data.first()[SEEDED] == true) return@withLock
        defaultSeasonalRules(::newId).forEach { dao.upsertRule(it.toEntity()) }
        store.edit { it[SEEDED] = true }
    }

    override suspend fun saveRule(rule: SeasonalRule) = dao.upsertRule(rule.toEntity())

    override suspend fun deleteRule(id: String) = dao.deleteRule(id)

    override suspend fun replaceRules(rules: List<SeasonalRule>) = dao.replaceRules(rules.map { it.toEntity() })

    override fun getCredit(wallpaperId: String): Flow<PhotoCredit?> = dao.getCredit(wallpaperId).map { entity ->
        entity?.let { PhotoCredit(it.unsplashId, it.photographer, it.photographerUrl, it.photoUrl) }
    }

    override fun getUserKey(): Flow<String?> = store.data.map { it[USER_KEY] }

    override suspend fun setUserKey(key: String?) {
        store.edit { prefs -> if (key.isNullOrBlank()) prefs.remove(USER_KEY) else prefs[USER_KEY] = key.trim() }
    }

    override suspend fun getEffectiveKey(): String? =
        getUserKey().first()?.takeIf { it.isNotBlank() } ?: BuildConfig.UNSPLASH_KEY.takeIf { it.isNotBlank() }

    override fun getStatus(): Flow<SeasonalStatus?> = store.data.map { prefs ->
        val outcome = prefs[STATUS_OUTCOME]?.let { name -> SeasonalOutcome.entries.find { it.name == name } }
        outcome?.let { SeasonalStatus(it, prefs[STATUS_QUERY], prefs[STATUS_HTTP_CODE], checkNotNull(prefs[STATUS_AT])) }
    }

    override suspend fun setStatus(status: SeasonalStatus) {
        store.edit { prefs ->
            prefs[STATUS_OUTCOME] = status.outcome.name
            if (status.query != null) prefs[STATUS_QUERY] = status.query else prefs.remove(STATUS_QUERY)
            if (status.httpCode != null) prefs[STATUS_HTTP_CODE] = status.httpCode else prefs.remove(STATUS_HTTP_CODE)
            prefs[STATUS_AT] = status.at
        }
    }

    override suspend fun getLastSearchAt(albumId: String): Long = store.data.first()[lastSearchKey(albumId)] ?: 0L

    override suspend fun setLastSearchAt(albumId: String, at: Long) {
        store.edit { it[lastSearchKey(albumId)] = at }
    }

    override suspend fun countPhotos(albumId: String): Int = dao.countWallpapers(albumId)

    override suspend fun getUnsplashIds(albumId: String): Set<String> = dao.getUnsplashIds(albumId).toSet()

    override suspend fun getSeasonalAlbumIds(): List<String> = dao.getAlbumIdsWithPrefix(SEASONAL_ALBUM_PREFIX)

    override fun photoFile(albumId: String, unsplashId: String): File =
        File(File(photosDir, albumId), "$unsplashId.jpg")

    override suspend fun addPhotos(rule: SeasonalRule, photos: List<SavedPhoto>) {
        if (photos.isEmpty()) return
        val now = System.currentTimeMillis()
        val wallpapers = photos.map { photo ->
            Wallpaper(
                id = newId(), albumId = rule.albumId, uri = photo.uri,
                fileName = "${photo.credit.photographer} · ${photo.credit.unsplashId}", dateModified = now,
                glare = photo.glare
            )
        }
        database.withTransaction {
            dao.insertAlbumIfAbsent(AlbumEntity(rule.albumId, albumName(rule), coverUri = null))
            albumRepository.addWallpapersToAlbum(rule.albumId, wallpapers) { _, _ -> }
            val stored = database.wallpaperDao().getOrderedWallpaperIdsByAlbum(rule.albumId).toSet()
            dao.insertCredits(wallpapers.zip(photos).filter { (wallpaper, _) -> wallpaper.id in stored }
                .map { (wallpaper, photo) ->
                    PhotoCreditEntity(
                        wallpaper.id, photo.credit.unsplashId, photo.credit.photographer,
                        photo.credit.photographerUrl, photo.credit.photoUrl
                    )
                })
        }
    }

    override suspend fun deleteAlbum(albumId: String) {
        albumRepository.deleteAlbum(albumId)
        store.edit { it.remove(nightTopUpKey(albumId)) }
        withContext(Dispatchers.IO) { File(photosDir, albumId).deleteRecursively() }
    }

    override fun getNightSettings(): Flow<NightSettings> = store.data.map { prefs ->
        val defaults = NightSettings()
        NightSettings(
            nightAware = prefs[NIGHT_AWARE] ?: defaults.nightAware,
            window = NightWindow(
                prefs[NIGHT_START_MINUTE]?.let(::timeOfMinute) ?: defaults.window.start,
                prefs[NIGHT_END_MINUTE]?.let(::timeOfMinute) ?: defaults.window.end
            ),
            keepSeasonalUnaltered = prefs[KEEP_SEASONAL_UNALTERED] ?: defaults.keepSeasonalUnaltered
        )
    }

    override suspend fun setNightSettings(settings: NightSettings) {
        store.edit { prefs ->
            prefs[NIGHT_AWARE] = settings.nightAware
            prefs[NIGHT_START_MINUTE] = minuteOf(settings.window.start)
            prefs[NIGHT_END_MINUTE] = minuteOf(settings.window.end)
            prefs[KEEP_SEASONAL_UNALTERED] = settings.keepSeasonalUnaltered
        }
    }

    override suspend fun countNightFriendly(albumId: String): Int =
        database.wallpaperDao().countWithGlareAtMost(albumId, NIGHT_GLARE_MAX)

    override suspend fun getUnmeasuredPhotos(albumId: String): List<UnmeasuredPhoto> =
        database.wallpaperDao().getUnmeasured(albumId).map { UnmeasuredPhoto(it.id, it.uri) }

    override suspend fun setGlare(wallpaperId: String, glare: Float) =
        database.wallpaperDao().setGlare(wallpaperId, glare)

    override suspend fun isNightTopUpDone(albumId: String): Boolean = store.data.first()[nightTopUpKey(albumId)] == true

    override suspend fun markNightTopUpDone(albumId: String) {
        store.edit { it[nightTopUpKey(albumId)] = true }
    }

    override fun photoUri(file: File): String =
        FileProvider.getUriForFile(context, "${context.packageName}.seasonal", file).toString()

    private fun albumName(rule: SeasonalRule) =
        "Seasonal · ${rule.query.replaceFirstChar { it.titlecase() }}"

    private companion object {
        const val PHOTOS_DIR = "seasonal"
    }
}

private fun SeasonalRule.toEntity() =
    SeasonalRuleEntity(id, query, from.toRuleText(), to.toRuleText(), priority, enabled)

private fun SeasonalRuleEntity.toDomain() = SeasonalRule(
    id, query, checkNotNull(parseRuleDay(fromDay)), checkNotNull(parseRuleDay(toDay)), priority, enabled
)

private fun newId() = UUID.randomUUID().toString()

private fun minuteOf(time: LocalTime) = time.hour * MINUTES_PER_HOUR + time.minute

private fun timeOfMinute(minute: Int): LocalTime? =
    minute.takeIf { it in 0 until MINUTES_PER_DAY }?.let { LocalTime.of(it / MINUTES_PER_HOUR, it % MINUTES_PER_HOUR) }

private const val MINUTES_PER_HOUR = 60
private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR
