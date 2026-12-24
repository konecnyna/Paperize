package com.anthonyla.paperize.data.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.data.database.dao.BufferedPhotoRow
import com.anthonyla.paperize.data.database.entities.PhotoCandidateEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryMigrationInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun everyLegacyVersionPreservesLibraryAndQueue() = runBlocking {
        for (version in 1..5) {
            val name = "migration-test-$version"
            context.deleteDatabase(name)
            try {
                createLegacyDatabase(name, version)
                val db = Room.databaseBuilder(context, PaperizeDatabase::class.java, name)
                    .addMigrations(*LIBRARY_MIGRATIONS).build()
                try {
                    assertEquals("My album", db.albumDao().getAlbumById("album")?.name)
                    assertEquals("content://image", db.albumDao().getAlbumById("album")?.coverUri)
                    val image = db.wallpaperDao().getWallpaperById("image")!!
                    assertEquals("folder", image.folderId)
                    assertEquals("photo.jpg", image.fileName)
                    assertEquals(7, image.displayOrder)
                    assertEquals(42L, image.addedAt)
                    assertEquals("content://image", db.folderDao().getFolderById("folder")?.coverUri)
                    assertEquals(listOf("image"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
                    assertEquals(if (version >= 3) "image" else null, db.wallpaperCurrentDao().getCurrentWallpaperFlow("album", ScreenType.HOME).first()?.id)
                    assertEquals(if (version >= 5) listOf("content://removed") else emptyList(), db.excludedWallpaperDao().getExcludedUris("folder"))
                    assertTrue(db.seasonalDao().getRules().first().isEmpty())
                    db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
                    db.albumDao().deleteAlbum("album")
                    assertNull(db.wallpaperDao().getWallpaperById("image"))
                    assertTrue(db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME).isEmpty())
                } finally { db.close() }
            } finally { context.deleteDatabase(name) }
        }
    }

    @Test fun seasonalVersionFiveKeepsRulesCreditsAndLibrary() = runBlocking {
        val name = "migration-test-seasonal-5"
        context.deleteDatabase(name)
        try {
            createLegacyDatabase(name, 4)
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.setForeignKeyConstraintsEnabled(true)
                db.execSQL("CREATE TABLE IF NOT EXISTS `seasonal_rules` (`id` TEXT NOT NULL, `query` TEXT NOT NULL, `fromDay` TEXT NOT NULL, `toDay` TEXT NOT NULL, `priority` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `photo_credits` (`wallpaperId` TEXT NOT NULL, `unsplashId` TEXT NOT NULL, `photographer` TEXT NOT NULL, `photographerUrl` TEXT NOT NULL, `photoUrl` TEXT NOT NULL, PRIMARY KEY(`wallpaperId`), FOREIGN KEY(`wallpaperId`) REFERENCES `wallpapers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                db.execSQL("INSERT INTO seasonal_rules VALUES ('rule', 'christmas lights', '12-20', '12-26', 20, 1)")
                db.execSQL("INSERT INTO photo_credits VALUES ('image', 'abc', 'Ann', 'https://unsplash.com/@ann', 'https://unsplash.com/photos/abc')")
                db.version = 5
            }
            val db = Room.databaseBuilder(context, PaperizeDatabase::class.java, name)
                .addMigrations(*LIBRARY_MIGRATIONS).build()
            try {
                assertEquals(listOf("christmas lights"), db.seasonalDao().getRules().first().map { it.query })
                assertEquals("Ann", db.seasonalDao().getCredit("image").first()?.photographer)
                assertEquals("photo.jpg", db.wallpaperDao().getWallpaperById("image")?.fileName)
                assertEquals(listOf("image"), db.wallpaperQueueDao().getQueuedWallpaperIds("album", ScreenType.HOME))
                assertTrue(db.excludedWallpaperDao().getExcludedUris("folder").isEmpty())
                db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
                db.albumDao().deleteAlbum("album")
                assertNull(db.seasonalDao().getCredit("image").first())
                assertEquals(1, db.seasonalDao().getRules().first().size)
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun seasonalVersionSevenGainsGlareAndKeepsAlbumsRulesAndCredits() = runBlocking {
        val name = "migration-test-seasonal-7"
        context.deleteDatabase(name)
        try {
            createFromSchema(name, 7)
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.setForeignKeyConstraintsEnabled(true)
                db.execSQL("INSERT INTO albums (id, name, coverUri, modifiedAt) VALUES ('seasonal-rule', 'Seasonal · Christmas lights', 'content://tree', 1)")
                db.execSQL("INSERT INTO wallpapers (id, albumId, folderId, uri, fileName, dateModified, displayOrder, addedAt) VALUES ('tree', 'seasonal-rule', NULL, 'content://tree', 'Ann · abc', 5, 0, 42)")
                db.execSQL("INSERT INTO wallpaper_queue (albumId, wallpaperId, screenType, queuePosition) VALUES ('seasonal-rule', 'tree', 'HOME', 0)")
                db.execSQL("INSERT INTO wallpaper_current (albumId, screenType, wallpaperId) VALUES ('seasonal-rule', 'HOME', 'tree')")
                db.execSQL("INSERT INTO seasonal_rules VALUES ('rule', 'christmas lights', '12-20', '12-26', 20, 1)")
                db.execSQL("INSERT INTO photo_credits VALUES ('tree', 'abc', 'Ann', 'https://unsplash.com/@ann', 'https://unsplash.com/photos/abc')")
                db.version = 7
            }
            val db = Room.databaseBuilder(context, PaperizeDatabase::class.java, name)
                .addMigrations(*LIBRARY_MIGRATIONS).build()
            try {
                assertEquals("Seasonal · Christmas lights", db.albumDao().getAlbumById("seasonal-rule")?.name)
                assertEquals(listOf("christmas lights"), db.seasonalDao().getRules().first().map { it.query })
                assertEquals("Ann", db.seasonalDao().getCredit("tree").first()?.photographer)
                val tree = db.wallpaperDao().getWallpaperById("tree")!!
                assertEquals("Ann · abc", tree.fileName)
                assertNull(tree.glare)
                assertEquals(listOf("tree"), db.wallpaperQueueDao().getQueuedWallpaperIds("seasonal-rule", ScreenType.HOME))
                assertEquals("tree", db.wallpaperCurrentDao().getCurrentWallpaperFlow("seasonal-rule", ScreenType.HOME).first()?.id)
                assertEquals(0, db.wallpaperDao().countWithGlareAtMost("seasonal-rule", 0.2f))
                db.wallpaperDao().setGlare("tree", 0.05f)
                assertEquals(1, db.wallpaperDao().countWithGlareAtMost("seasonal-rule", 0.2f))
                db.openHelper.readableDatabase.query("PRAGMA user_version").use { it.moveToFirst(); assertEquals(9, it.getInt(0)) }
                db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun seasonalVersionEightGainsCandidatesAndKeepsAlbumsPhotosRulesCreditsAndCurrent() = runBlocking {
        val name = "migration-test-seasonal-8"
        context.deleteDatabase(name)
        try {
            createFromSchema(name, 8)
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.setForeignKeyConstraintsEnabled(true)
                db.execSQL("INSERT INTO albums (id, name, coverUri, modifiedAt) VALUES ('seasonal-rule', 'Seasonal · Christmas lights', 'content://tree', 1)")
                db.execSQL("INSERT INTO albums (id, name, coverUri, modifiedAt) VALUES ('family', 'Family', NULL, 2)")
                db.execSQL("INSERT INTO wallpapers (id, albumId, folderId, uri, fileName, dateModified, displayOrder, addedAt, glare) VALUES ('tree', 'seasonal-rule', NULL, 'content://tree', 'Ann · abc', 5, 0, 42, 0.05)")
                db.execSQL("INSERT INTO wallpapers (id, albumId, folderId, uri, fileName, dateModified, displayOrder, addedAt, glare) VALUES ('snow', 'seasonal-rule', NULL, 'content://snow', 'Bo · def', 6, 1, 43, 0.85)")
                db.execSQL("INSERT INTO wallpapers (id, albumId, folderId, uri, fileName, dateModified, displayOrder, addedAt, glare) VALUES ('kid', 'family', NULL, 'content://kid', 'kid.jpg', 7, 0, 44, NULL)")
                db.execSQL("INSERT INTO wallpaper_queue (albumId, wallpaperId, screenType, queuePosition) VALUES ('seasonal-rule', 'snow', 'HOME', 0)")
                db.execSQL("INSERT INTO wallpaper_current (albumId, screenType, wallpaperId) VALUES ('seasonal-rule', 'LIVE', 'tree')")
                db.execSQL("INSERT INTO seasonal_rules VALUES ('rule', 'christmas lights', '12-20', '12-26', 20, 1)")
                db.execSQL("INSERT INTO photo_credits VALUES ('tree', 'abc', 'Ann', 'https://unsplash.com/@ann', 'https://unsplash.com/photos/abc')")
                db.execSQL("INSERT INTO photo_credits VALUES ('snow', 'def', 'Bo', 'https://unsplash.com/@bo', 'https://unsplash.com/photos/def')")
                db.version = 8
            }
            val db = Room.databaseBuilder(context, PaperizeDatabase::class.java, name)
                .addMigrations(*LIBRARY_MIGRATIONS).build()
            try {
                db.openHelper.readableDatabase.query("PRAGMA user_version").use { it.moveToFirst(); assertEquals(9, it.getInt(0)) }
                assertEquals("Seasonal · Christmas lights", db.albumDao().getAlbumById("seasonal-rule")?.name)
                assertEquals("Family", db.albumDao().getAlbumById("family")?.name)
                assertEquals(listOf("christmas lights"), db.seasonalDao().getRules().first().map { it.query })
                assertEquals("Ann", db.seasonalDao().getCredit("tree").first()?.photographer)
                assertEquals("Bo", db.seasonalDao().getCredit("snow").first()?.photographer)
                assertEquals(0.05f, db.wallpaperDao().getWallpaperById("tree")!!.glare)
                assertEquals("kid.jpg", db.wallpaperDao().getWallpaperById("kid")?.fileName)
                assertEquals(listOf("snow"), db.wallpaperQueueDao().getQueuedWallpaperIds("seasonal-rule", ScreenType.HOME))
                assertEquals("tree", db.wallpaperCurrentDao().getCurrentWallpaperFlow("seasonal-rule", ScreenType.LIVE).first()?.id)

                val candidates = db.candidateDao()
                assertTrue(candidates.getCandidates("seasonal-rule").isEmpty())
                assertEquals(
                    listOf(BufferedPhotoRow("tree", "abc", 0.05f, 42), BufferedPhotoRow("snow", "def", 0.85f, 43)),
                    candidates.getBufferedPhotos("seasonal-rule")
                )
                assertEquals(listOf("tree"), candidates.getCurrentWallpaperIds("seasonal-rule"))
                val fresh = PhotoCandidateEntity("seasonal-rule", "ghi", "raw", "thumb", "Cy", "cu", "pu", "dl", "#101010", null, 9, 0, null)
                candidates.insertCandidates(listOf(fresh, fresh.copy(creditName = "duplicate")))
                candidates.markUsed("seasonal-rule", "ghi", 50)
                val stored = candidates.getCandidates("seasonal-rule").single()
                assertEquals("Cy", stored.creditName)
                assertEquals(1, stored.usedCount)
                assertEquals(50L, stored.lastUsedAt)
                db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
    }

    private fun createFromSchema(name: String, version: Int) {
        val schema = InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.anthonyla.paperize.data.database.PaperizeDatabase/$version.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (index in 0 until entities.length()) {
                val entity = entities.getJSONObject(index)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                if (indices != null) for (i in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (index in 0 until setup.length()) db.execSQL(setup.getString(index))
            db.version = version
        }
    }

    private fun createLegacyDatabase(name: String, version: Int) {
        val schema = InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.anthonyla.paperize.data.database.PaperizeDatabase/${maxOf(version, 4)}.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database").getJSONArray("entities") }
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.setForeignKeyConstraintsEnabled(true)
            for (index in 0 until schema.length()) {
                val entity = schema.getJSONObject(index)
                val table = entity.getString("tableName")
                if (table == "wallpaper_current" && version < 3) continue
                var create = entity.getString("createSql").replace("\${TABLE_NAME}", table)
                if (table == "wallpapers") create = when (version) {
                    1 -> create.replace("`mediaType` TEXT NOT NULL, ", "")
                    2, 3 -> create.replace("PRIMARY KEY(`id`)", "`cropOffsetX` REAL, `cropOffsetY` REAL, `cropScale` REAL, PRIMARY KEY(`id`)")
                    else -> create
                }
                db.execSQL(create)
                val indices = entity.optJSONArray("indices")
                if (indices != null) for (i in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            db.execSQL("INSERT INTO albums VALUES ('album', 'My album', 'content://image', 1, 2)")
            db.execSQL("INSERT INTO folders (id, albumId, name, uri, coverUri, dateModified, displayOrder, addedAt) VALUES ('folder', 'album', 'Photos', 'content://tree', 'content://image', 3, 0, 4)")
            val mediaColumn = if (version > 1) ", mediaType" else ""
            val mediaValue = if (version > 1) ", 'IMAGE'" else ""
            db.execSQL("INSERT INTO wallpapers (id, albumId, folderId, uri, fileName, dateModified, displayOrder, sourceType, addedAt$mediaColumn) VALUES ('image', 'album', 'folder', 'content://image', 'photo.jpg', 5, 7, 'FOLDER', 42$mediaValue)")
            db.execSQL("INSERT INTO wallpaper_queue VALUES (1, 'album', 'image', 'HOME', 2, 6)")
            if (version >= 3) db.execSQL("INSERT INTO wallpaper_current VALUES ('album', 'HOME', 'image', 9)")
            if (version >= 5) db.execSQL("INSERT INTO excluded_wallpapers (folderId, uri, id, fileName, dateModified, displayOrder, addedAt) VALUES ('folder', 'content://removed', 'removed', 'removed.jpg', 5, 8, 43)")
            db.version = version
        }
    }
}
