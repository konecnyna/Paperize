package com.anthonyla.paperize.presentation.common

import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.anthonyla.paperize.service.livewallpaper.PaperizeLiveWallpaperService

private fun liveWallpaperPickerIntents(context: Context): List<Intent> = listOf(
    Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
        WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
        ComponentName(context, PaperizeLiveWallpaperService::class.java)
    ),
    Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER),
    Intent(Settings.ACTION_SETTINGS)
)

internal fun Context.openLiveWallpaperPicker() = startFirstAvailable(*liveWallpaperPickerIntents(this).toTypedArray())

@Composable
internal fun rememberLiveWallpaperPicker(onDeclined: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val declined by rememberUpdatedState(onDeclined)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!PaperizeLiveWallpaperService.isActive(context)) declined()
    }
    return {
        liveWallpaperPickerIntents(context).firstOrNull { intent ->
            try {
                launcher.launch(intent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        } ?: declined()
    }
}
