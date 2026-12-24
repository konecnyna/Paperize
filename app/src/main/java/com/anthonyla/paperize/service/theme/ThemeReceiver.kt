package com.anthonyla.paperize.service.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.anthonyla.paperize.domain.platform.SystemNightMode
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@Singleton
class ThemeReceiver @Inject constructor(
    @param:ApplicationContext private val context: Context,
    systemNightMode: SystemNightMode,
    repainter: SeasonalThemeRepaint
) {
    private val watch = ThemeWatch(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        systemNightMode::isActive,
        repainter
    )
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = watch.onConfigurationChanged()
    }

    fun register() {
        if (registered) return
        registered = true
        watch.start()
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    fun onConfigurationChanged() = watch.onConfigurationChanged()
}
