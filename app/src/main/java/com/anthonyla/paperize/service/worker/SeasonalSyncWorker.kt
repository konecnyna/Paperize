package com.anthonyla.paperize.service.worker

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.SeasonalStatus
import com.anthonyla.paperize.presentation.MainActivity
import com.anthonyla.paperize.presentation.screens.seasonal.statusText
import com.anthonyla.paperize.service.seasonal.SeasonalSync
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeService
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

@HiltWorker
class SeasonalSyncWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted workerParams: WorkerParameters,
    private val seasonalSync: SeasonalSync
) : CoroutineWorker(context, workerParams) {

    /** Always succeeds: failures are recorded in the seasonal status and retried next run. */
    override suspend fun doWork(): Result {
        runCatchingCancellable { seasonalSync.sync(force = inputData.getBoolean(KEY_FORCE, false)) }
            .onSuccess { failure -> failure?.let(::notifyFailure) }
            .onFailure { Log.e(TAG, "Seasonal sync failed", it) }
        return Result.success()
    }

    private fun notifyFailure(status: SeasonalStatus) {
        val notification = NotificationCompat.Builder(context, WallpaperChangeService.NOTIFICATION_CHANNEL_ID)
            .setContentTitle(context.getString(R.string.seasonal_wallpapers))
            .setContentText(statusText(context, status))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val KEY_FORCE = "force"
        private const val TAG = "SeasonalSyncWorker"
        private const val NOTIFICATION_ID = 3
    }
}
