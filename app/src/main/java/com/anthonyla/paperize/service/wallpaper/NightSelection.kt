package com.anthonyla.paperize.service.wallpaper

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.isNight
import com.anthonyla.paperize.domain.model.isSeasonalAlbum
import com.anthonyla.paperize.domain.model.nightPool
import com.anthonyla.paperize.domain.model.nightRotation
import com.anthonyla.paperize.domain.platform.SystemNightMode
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import java.time.Clock
import java.time.LocalTime
import javax.inject.Inject
import kotlin.random.Random
import kotlinx.coroutines.flow.first

interface SeasonalNight {
    suspend fun candidates(albumId: String, screenType: ScreenType, shuffle: Boolean): List<Wallpaper>?

    suspend fun keepsOriginalLook(albumId: String?): Boolean

    data object Off : SeasonalNight {
        override suspend fun candidates(albumId: String, screenType: ScreenType, shuffle: Boolean): List<Wallpaper>? = null

        override suspend fun keepsOriginalLook(albumId: String?): Boolean = false
    }
}

class NightSelection(
    private val seasonal: SeasonalRepository,
    private val wallpapers: WallpaperRepository,
    private val systemNightMode: SystemNightMode,
    private val clock: Clock,
    private val random: Random
) : SeasonalNight {
    @Inject constructor(
        seasonal: SeasonalRepository,
        wallpapers: WallpaperRepository,
        systemNightMode: SystemNightMode,
        clock: Clock
    ) : this(seasonal, wallpapers, systemNightMode, clock, Random.Default)

    override suspend fun candidates(albumId: String, screenType: ScreenType, shuffle: Boolean): List<Wallpaper>? {
        if (!isSeasonalAlbum(albumId)) return null
        val settings = seasonal.getNightSettings().first()
        if (!settings.nightAware) return null
        if (!isNight(systemNightMode.isActive(), LocalTime.now(clock), settings.window)) return null
        val album = wallpapers.getOrderedGlare(albumId)
        if (album.isEmpty()) return null
        val current = wallpapers.getCurrentWallpaperId(albumId, screenType)
        return nightRotation(album.map { it.id }, nightPool(album), current, shuffle, random)
            .take(MAX_WALLPAPER_LOAD_RETRIES)
            .mapNotNull { wallpapers.getWallpaperById(it) }
    }

    override suspend fun keepsOriginalLook(albumId: String?): Boolean =
        isSeasonalAlbum(albumId) && seasonal.getNightSettings().first().keepSeasonalUnaltered
}
