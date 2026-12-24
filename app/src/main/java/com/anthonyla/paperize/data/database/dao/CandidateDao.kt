package com.anthonyla.paperize.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.anthonyla.paperize.data.database.entities.PhotoCandidateEntity
import kotlinx.coroutines.flow.Flow

data class BufferedPhotoRow(val id: String, val unsplashId: String?, val glare: Float?, val addedAt: Long)

@Dao
interface CandidateDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCandidates(candidates: List<PhotoCandidateEntity>)

    @Query("SELECT * FROM photo_candidates WHERE albumId = :albumId")
    suspend fun getCandidates(albumId: String): List<PhotoCandidateEntity>

    @Query("SELECT COUNT(*) FROM photo_candidates WHERE albumId = :albumId")
    fun countCandidates(albumId: String): Flow<Int>

    @Query("UPDATE photo_candidates SET usedCount = usedCount + 1, lastUsedAt = :at WHERE albumId = :albumId AND unsplashId = :unsplashId")
    suspend fun markUsed(albumId: String, unsplashId: String, at: Long)

    @Query("UPDATE photo_candidates SET glare = :glare WHERE albumId = :albumId AND unsplashId = :unsplashId")
    suspend fun setGlare(albumId: String, unsplashId: String, glare: Float)

    @Query("DELETE FROM photo_candidates WHERE albumId = :albumId AND unsplashId IN (:unsplashIds)")
    suspend fun deleteCandidates(albumId: String, unsplashIds: List<String>)

    @Query("DELETE FROM photo_candidates WHERE albumId = :albumId")
    suspend fun deleteAlbumCandidates(albumId: String)

    @Query("SELECT w.id, c.unsplashId, w.glare, w.addedAt FROM wallpapers w LEFT JOIN photo_credits c ON c.wallpaperId = w.id WHERE w.albumId = :albumId ORDER BY w.displayOrder, w.id")
    suspend fun getBufferedPhotos(albumId: String): List<BufferedPhotoRow>

    @Query("SELECT wallpaperId FROM wallpaper_current WHERE albumId = :albumId")
    suspend fun getCurrentWallpaperIds(albumId: String): List<String>
}
