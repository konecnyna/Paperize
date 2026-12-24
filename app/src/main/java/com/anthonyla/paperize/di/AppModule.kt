package com.anthonyla.paperize.di

import android.app.WallpaperManager
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.anthonyla.paperize.data.AppData
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.repository.AlbumRepositoryImpl
import com.anthonyla.paperize.data.repository.SettingsRepositoryImpl
import com.anthonyla.paperize.data.repository.WallpaperRepositoryImpl
import com.anthonyla.paperize.data.seasonal.SeasonalRepositoryImpl
import com.anthonyla.paperize.data.seasonal.UnsplashHttpSource
import com.anthonyla.paperize.data.source.AndroidDocumentSource
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.SeasonalRefresh
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.UnsplashSource
import com.anthonyla.paperize.domain.platform.SystemNightMode
import com.anthonyla.paperize.domain.source.GlareMeter
import com.anthonyla.paperize.service.AndroidSystemNightMode
import com.anthonyla.paperize.service.AndroidWallpaperActions
import com.anthonyla.paperize.service.image.AndroidGlareMeter
import com.anthonyla.paperize.service.wallpaper.SeasonalSelection
import com.anthonyla.paperize.service.wallpaper.SeasonalNight
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    fun providePaperizeDatabase(@ApplicationContext context: Context): PaperizeDatabase = AppData.open(context).database

    @Provides
    fun provideSettingsStore(@ApplicationContext context: Context): DataStore<Preferences> = AppData.open(context).settings

    @Provides
    @SeasonalStore
    fun provideSeasonalStore(@ApplicationContext context: Context): DataStore<Preferences> = AppData.open(context).seasonal

    @Provides
    fun provideWallpaperManager(@ApplicationContext context: Context): WallpaperManager =
        WallpaperManager.getInstance(context)

    @Provides
    fun provideDocumentSource(source: AndroidDocumentSource): DocumentSource = source

    @Provides
    fun provideAlbumRepository(repository: AlbumRepositoryImpl): AlbumRepository = repository

    @Provides
    fun provideWallpaperRepository(repository: WallpaperRepositoryImpl): WallpaperRepository = repository

    @Provides
    fun provideSettingsRepository(repository: SettingsRepositoryImpl): SettingsRepository = repository

    @Provides
    fun provideRotationScheduler(scheduler: WallpaperScheduler): RotationScheduler = scheduler

    @Provides
    fun provideWallpaperActions(actions: AndroidWallpaperActions): WallpaperActions = actions

    @Provides
    fun provideSeasonalRepository(repository: SeasonalRepositoryImpl): SeasonalRepository = repository

    @Provides
    fun provideUnsplashSource(source: UnsplashHttpSource): UnsplashSource = source

    @Provides
    fun provideClock(): Clock = Clock.systemDefaultZone()

    @Provides
    fun provideGlareMeter(meter: AndroidGlareMeter): GlareMeter = meter

    @Provides
    fun provideSystemNightMode(nightMode: AndroidSystemNightMode): SystemNightMode = nightMode

    @Provides
    fun provideSeasonalNight(selection: SeasonalSelection): SeasonalNight = selection

    @Provides
    fun provideSeasonalRefresh(scheduler: WallpaperScheduler): SeasonalRefresh = SeasonalRefresh { scheduler.syncSeasonsNow() }
}
