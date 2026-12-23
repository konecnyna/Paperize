package com.anthonyla.paperize.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.entities.PhotoCreditEntity
import com.anthonyla.paperize.data.database.entities.SeasonalRuleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SeasonalDao {
    @Query("SELECT * FROM seasonal_rules ORDER BY priority, fromDay, query")
    fun getRules(): Flow<List<SeasonalRuleEntity>>

    @Upsert
    suspend fun upsertRule(rule: SeasonalRuleEntity)

    @Query("DELETE FROM seasonal_rules WHERE id = :id")
    suspend fun deleteRule(id: String)

    @Transaction
    suspend fun replaceRules(rules: List<SeasonalRuleEntity>) {
        deleteAllRules()
        rules.forEach { upsertRule(it) }
    }

    @Query("DELETE FROM seasonal_rules")
    suspend fun deleteAllRules()

    /** Never REPLACE: that deletes the album row and cascades to its wallpapers. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAlbumIfAbsent(album: AlbumEntity)

    @Query("SELECT id FROM albums WHERE id LIKE :prefix || '%'")
    suspend fun getAlbumIdsWithPrefix(prefix: String): List<String>

    @Query("SELECT COUNT(*) FROM wallpapers WHERE albumId = :albumId")
    suspend fun countWallpapers(albumId: String): Int

    @Query("SELECT c.unsplashId FROM photo_credits c JOIN wallpapers w ON w.id = c.wallpaperId WHERE w.albumId = :albumId")
    suspend fun getUnsplashIds(albumId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCredits(credits: List<PhotoCreditEntity>)

    @Query("SELECT * FROM photo_credits WHERE wallpaperId = :wallpaperId")
    fun getCredit(wallpaperId: String): Flow<PhotoCreditEntity?>
}
