package com.anthonyla.paperize.service.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.DailyPair
import com.anthonyla.paperize.domain.model.SLOT_QUIET_PERIOD
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal const val WORK_NAME_HOME = "wallpaper_change_home"
internal const val WORK_NAME_LOCK = "wallpaper_change_lock"
internal const val WORK_NAME_BOTH = "wallpaper_change_both"
internal const val WORK_NAME_LIVE = "wallpaper_change_live"
internal const val WORK_NAME_SLOT_PREFIX = "wallpaper_slot_"
internal const val WORK_NAME_REFRESH = "album_refresh"
private const val WORK_NAME_FOREGROUND_REFRESH = "album_refresh_on_foreground"
internal const val WORK_NAME_SEASONAL = "seasonal_sync"
private const val WORK_NAME_SEASONAL_NOW = "seasonal_sync_now"

@Singleton
class WallpaperScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context
) : RotationScheduler {
    // Lazy: the Application injects this before WorkManager can read its Hilt worker factory.
    private val workManager by lazy { WorkManager.getInstance(context) }

    fun scheduleWallpaperChange(
        screenType: ScreenType,
        intervalMinutes: Int,
        update: ScheduleUpdate = ScheduleUpdate.Edit()
    ) {
        val interval = intervalMinutes.toLong()
        val workRequest = PeriodicWorkRequestBuilder<WallpaperChangeWorker>(interval, TimeUnit.MINUTES)
            .setInputData(WallpaperChangeWorker.inputFor(screenType))
            .apply {
                // Otherwise new work runs at once; UPDATE counts this from the first enqueue, keeping a countdown
                setInitialDelay(update.initialDelayMinutes(interval), TimeUnit.MINUTES)
                // Restarts the countdown of existing work; UPDATE keeps a pending one until it runs or is replaced
                if (update is ScheduleUpdate.Edit && screenType in update.resetCountdowns) {
                    setNextScheduleTimeOverride(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(interval))
                }
            }
            .build()

        // UPDATE, not REPLACE: replaced periodic work starts a new first period.
        workManager.enqueueUniquePeriodicWork(workName(screenType), update.policy, workRequest)
    }

    override fun resetAfterManualChange(screenType: ScreenType, settings: ScheduleSettings, wallpaperMode: WallpaperMode) {
        val screens = scheduledScreensToReset(screenType, settings, wallpaperMode)
        val update = ScheduleUpdate.Edit(screens)
        screens.forEach { screen ->
            if (settings.usesDailyPair(screen)) {
                scheduleSlot(screen, settings.dailyPair, ExistingWorkPolicy.REPLACE, SLOT_QUIET_PERIOD)
            } else {
                scheduleWallpaperChange(screen, settings.intervalMinutes(screen), update)
            }
        }
    }

    override fun scheduleNextSlot(screenType: ScreenType, settings: ScheduleSettings) =
        scheduleSlot(screenType, settings.dailyPair, ExistingWorkPolicy.APPEND_OR_REPLACE, SLOT_QUIET_PERIOD)

    private fun scheduleSlot(screenType: ScreenType, pair: DailyPair, policy: ExistingWorkPolicy, quiet: Duration) {
        val now = ZonedDateTime.now()
        val request = OneTimeWorkRequestBuilder<WallpaperChangeWorker>()
            .setInputData(WallpaperChangeWorker.inputFor(screenType, slot = true))
            .setInitialDelay(Duration.between(now, pair.nextSlot(now, quiet)))
            .build()
        workManager.enqueueUniqueWork(slotWorkName(screenType), policy, request)
    }

    override fun updateSchedules(
        settings: ScheduleSettings,
        mode: WallpaperMode,
        update: ScheduleUpdate
    ) {
        if (!settings.isRotating(mode)) return cancelAll()
        val targets = settings.periodicScreens(mode)
        for (screen in ScreenType.entries) {
            when {
                screen !in targets -> {
                    workManager.cancelUniqueWork(workName(screen))
                    workManager.cancelUniqueWork(slotWorkName(screen))
                }
                settings.usesDailyPair(screen) -> {
                    workManager.cancelUniqueWork(workName(screen))
                    scheduleSlot(screen, settings.dailyPair, update.slotPolicy, SLOT_QUIET_PERIOD)
                }
                else -> {
                    workManager.cancelUniqueWork(slotWorkName(screen))
                    scheduleWallpaperChange(screen, settings.intervalMinutes(screen), update)
                }
            }
        }
        scheduleDailyAlbumRefresh(update.policy)
    }

    override fun cancelAll() {
        ScreenType.entries.forEach {
            workManager.cancelUniqueWork(workName(it))
            workManager.cancelUniqueWork(slotWorkName(it))
        }
        workManager.cancelUniqueWork(WORK_NAME_REFRESH)
    }

    fun refreshAlbumsNow() {
        workManager.enqueueUniqueWork(
            WORK_NAME_FOREGROUND_REFRESH,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AlbumRefreshWorker>().build()
        )
    }

    /**
     * Hourly, so a new rule takes over within an hour of midnight. Runs offline too: it only
     * calls Unsplash when a winning rule's album is empty.
     */
    fun scheduleSeasonalSync() {
        workManager.enqueueUniquePeriodicWork(
            WORK_NAME_SEASONAL,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SeasonalSyncWorker>(1, TimeUnit.HOURS).build()
        )
    }

    /**
     * [force] skips the wait after a failed search, for an explicit retry. Never replaces a
     * running sync: cancelling it mid-download wastes the metered search it already made.
     */
    fun syncSeasonsNow(force: Boolean = false) {
        workManager.enqueueUniqueWork(
            WORK_NAME_SEASONAL_NOW,
            if (force) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SeasonalSyncWorker>()
                .setInputData(workDataOf(SeasonalSyncWorker.KEY_FORCE to force))
                .build()
        )
    }

    private fun scheduleDailyAlbumRefresh(policy: ExistingPeriodicWorkPolicy) {
        val now = ZonedDateTime.now()
        val today3am = now.toLocalDate().atTime(3, 0).atZone(now.zone)
        val next3am = if (today3am.isAfter(now)) today3am else today3am.plusDays(1)
        val workRequest = PeriodicWorkRequestBuilder<AlbumRefreshWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(Duration.between(now, next3am))
            .build()
        workManager.enqueueUniquePeriodicWork(WORK_NAME_REFRESH, policy, workRequest)
    }

    private val ScheduleUpdate.policy: ExistingPeriodicWorkPolicy
        get() = when (this) {
            ScheduleUpdate.ChangerToggled, ScheduleUpdate.Resume -> ExistingPeriodicWorkPolicy.KEEP
            is ScheduleUpdate.Edit -> ExistingPeriodicWorkPolicy.UPDATE
        }

    private val ScheduleUpdate.slotPolicy: ExistingWorkPolicy
        get() = when (this) {
            ScheduleUpdate.ChangerToggled, ScheduleUpdate.Resume -> ExistingWorkPolicy.KEEP
            is ScheduleUpdate.Edit -> ExistingWorkPolicy.REPLACE
        }

    private fun slotWorkName(screenType: ScreenType): String = WORK_NAME_SLOT_PREFIX + screenType.name.lowercase()

    private fun workName(screenType: ScreenType): String = when (screenType) {
        ScreenType.HOME -> WORK_NAME_HOME
        ScreenType.LOCK -> WORK_NAME_LOCK
        ScreenType.BOTH -> WORK_NAME_BOTH
        ScreenType.LIVE -> WORK_NAME_LIVE
    }
}

internal fun ScheduleUpdate.initialDelayMinutes(interval: Long): Long = if (this == ScheduleUpdate.ChangerToggled) 0 else interval

private fun ScheduleSettings.periodicScreens(mode: WallpaperMode): Set<ScreenType> =
    if (!enableChanger || visibleLiveInterval(mode) != null) emptySet() else activeScreens(mode)

internal fun scheduledScreensToReset(
    manualScreen: ScreenType,
    settings: ScheduleSettings,
    wallpaperMode: WallpaperMode
): Set<ScreenType> {
    return settings.periodicScreens(wallpaperMode).filterTo(mutableSetOf()) { screen ->
        when (screen) {
            ScreenType.LIVE -> manualScreen == ScreenType.LIVE
            ScreenType.BOTH -> manualScreen != ScreenType.LIVE
            else -> manualScreen == screen || manualScreen == ScreenType.BOTH
        }
    }
}
