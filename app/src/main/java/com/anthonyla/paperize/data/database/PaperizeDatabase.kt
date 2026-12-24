package com.anthonyla.paperize.data.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.anthonyla.paperize.data.database.dao.AlbumDao
import com.anthonyla.paperize.data.database.dao.CandidateDao
import com.anthonyla.paperize.data.database.dao.ExcludedWallpaperDao
import com.anthonyla.paperize.data.database.dao.FolderDao
import com.anthonyla.paperize.data.database.dao.SeasonalDao
import com.anthonyla.paperize.data.database.dao.WallpaperCurrentDao
import com.anthonyla.paperize.data.database.dao.WallpaperDao
import com.anthonyla.paperize.data.database.dao.WallpaperQueueDao
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.database.entities.ExcludedWallpaperEntity
import com.anthonyla.paperize.data.database.entities.FolderEntity
import com.anthonyla.paperize.data.database.entities.PhotoCandidateEntity
import com.anthonyla.paperize.data.database.entities.PhotoCreditEntity
import com.anthonyla.paperize.data.database.entities.SeasonalRuleEntity
import com.anthonyla.paperize.data.database.entities.WallpaperCurrentEntity
import com.anthonyla.paperize.data.database.entities.WallpaperEntity
import com.anthonyla.paperize.data.database.entities.WallpaperQueueEntity

@Database(
    entities = [
        AlbumEntity::class,
        WallpaperEntity::class,
        FolderEntity::class,
        WallpaperQueueEntity::class,
        WallpaperCurrentEntity::class,
        ExcludedWallpaperEntity::class,
        SeasonalRuleEntity::class,
        PhotoCreditEntity::class,
        PhotoCandidateEntity::class
    ],
    version = 9,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6, spec = DropUnreadColumns::class),
        AutoMigration(from = 6, to = 7, spec = AddSeasonalTables::class),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9)
    ]
)
abstract class PaperizeDatabase : RoomDatabase() {
    abstract fun albumDao(): AlbumDao
    abstract fun wallpaperDao(): WallpaperDao
    abstract fun folderDao(): FolderDao
    abstract fun wallpaperQueueDao(): WallpaperQueueDao
    abstract fun wallpaperCurrentDao(): WallpaperCurrentDao
    abstract fun excludedWallpaperDao(): ExcludedWallpaperDao
    abstract fun seasonalDao(): SeasonalDao
    abstract fun candidateDao(): CandidateDao
}

@DeleteColumn(tableName = "albums", columnName = "createdAt")
@DeleteColumn(tableName = "folders", columnName = "dateModified")
@DeleteColumn(tableName = "folders", columnName = "displayOrder")
@DeleteColumn(tableName = "wallpapers", columnName = "sourceType")
@DeleteColumn(tableName = "wallpapers", columnName = "mediaType")
@DeleteColumn(tableName = "wallpaper_queue", columnName = "addedAt")
@DeleteColumn(tableName = "wallpaper_current", columnName = "appliedAt")
internal class DropUnreadColumns : AutoMigrationSpec

internal class AddSeasonalTables : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL(CREATE_EXCLUDED_WALLPAPERS)
    }

    private companion object {
        const val CREATE_EXCLUDED_WALLPAPERS = "CREATE TABLE IF NOT EXISTS `excluded_wallpapers` (`folderId` TEXT NOT NULL, `uri` TEXT NOT NULL, `id` TEXT NOT NULL, `fileName` TEXT NOT NULL, `dateModified` INTEGER NOT NULL, `displayOrder` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`folderId`, `uri`), FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
    }
}
