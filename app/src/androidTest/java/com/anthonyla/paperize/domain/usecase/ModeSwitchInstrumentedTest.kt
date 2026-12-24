package com.anthonyla.paperize.domain.usecase

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.data.AppData
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.repository.AlbumRepositoryImpl
import com.anthonyla.paperize.data.repository.SettingsRepositoryImpl
import com.anthonyla.paperize.data.repository.WallpaperRepositoryImpl
import com.anthonyla.paperize.data.source.AndroidDocumentSource
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.withRawStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModeSwitchInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, PaperizeDatabase::class.java).build()
    private val settings = SettingsRepositoryImpl(AppData.open(context).settings)
    private val changes = mutableListOf<ScreenType?>()
    private var cancelled = 0
    private val actions = object : WallpaperActions {
        override fun change(screen: ScreenType?) { changes += screen }
        override fun apply(wallpaperId: String, screen: ScreenType, startSequenceHere: Boolean) = Unit
        override fun reapplyEffects() = Unit
        override fun isLiveWallpaperActive() = true
    }
    private val scheduler = object : RotationScheduler {
        override fun updateSchedules(settings: ScheduleSettings, mode: WallpaperMode, update: ScheduleUpdate) = Unit
        override fun resetAfterManualChange(screenType: ScreenType, settings: ScheduleSettings, wallpaperMode: WallpaperMode) = Unit
        override fun scheduleNextSlot(screenType: ScreenType, settings: ScheduleSettings) = Unit
        override fun cancelAll() { cancelled++ }
    }
    private val coordinator = SettingsCoordinator(
        settings, WallpaperRepositoryImpl(db), AlbumRepositoryImpl(AndroidDocumentSource(context), db), scheduler, actions
    )

    @After fun close() = db.close()

    @Test fun switchingStaticToLiveAndBackKeepsEveryRowAndPaintsOncePerSwitch() = runBlocking {
        seed()
        val before = rowCounts()
        val initial = ScheduleSettings(
            enableChanger = true, homeEnabled = true, lockEnabled = true, homeAlbumId = "a", lockAlbumId = "a", homeIntervalMinutes = 45
        )
        withRawStore(context) {
            settings.switchWallpaperMode(WallpaperMode.STATIC) { initial }

            coordinator.switchMode(WallpaperMode.LIVE)
            assertEquals(before, rowCounts())
            assertEquals(initial.copy(liveAlbumId = "a"), settings.getScheduleSettings())
            assertEquals(listOf<ScreenType?>(ScreenType.LIVE), changes)

            coordinator.switchMode(WallpaperMode.STATIC)
            assertEquals(before, rowCounts())
            assertEquals(initial.copy(liveAlbumId = "a"), settings.getScheduleSettings())
            assertEquals(WallpaperMode.STATIC, settings.getWallpaperMode())
            assertEquals(listOf(ScreenType.LIVE, ScreenType.BOTH), changes)
            assertEquals(0, cancelled)
        }
    }

    private fun seed() = db.openHelper.writableDatabase.run {
        execSQL("INSERT INTO albums VALUES ('a', 'Seasonal', NULL, 1)")
        listOf("w1", "w2", "w3").forEachIndexed { index, id ->
            execSQL("INSERT INTO wallpapers VALUES ('$id', 'a', NULL, 'content://$id', '$id.jpg', 1, $index, 1, 0.5)")
            execSQL("INSERT INTO wallpaper_queue (albumId, wallpaperId, screenType, queuePosition) VALUES ('a', '$id', 'HOME', $index)")
            execSQL("INSERT INTO photo_credits VALUES ('$id', 'u$id', 'Ann', 'https://unsplash.com/@ann', 'https://unsplash.com/photos/u$id')")
        }
        execSQL("INSERT INTO wallpaper_current VALUES ('a', 'HOME', 'w1')")
        execSQL("INSERT INTO seasonal_rules VALUES ('winter', 'snow', '12-01', '02-28', 1, 1)")
        execSQL("INSERT INTO photo_candidates VALUES ('a', 'c1', 'raw', 'thumb', 'Ann', 'url', 'photo', 'dl', '#000000', NULL, 1, 0, NULL)")
    }

    private fun rowCounts(): Map<String, Long> = TABLES.associateWith { table ->
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getLong(0) }
    }

    private companion object {
        val TABLES = listOf(
            "albums", "wallpapers", "wallpaper_queue", "wallpaper_current", "photo_credits", "seasonal_rules", "photo_candidates"
        )
    }
}
