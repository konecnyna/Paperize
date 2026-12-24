package com.anthonyla.paperize.service.theme

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.util.Log
import androidx.core.content.ContextCompat
import com.anthonyla.paperize.domain.platform.SystemNightMode
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

fun Configuration.isDark(): Boolean =
    uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

fun Intent.reportedDark(): Boolean? {
    val uiMode = getIntExtra(EXTRA_UI_MODE, Configuration.UI_MODE_NIGHT_UNDEFINED)
    return when (uiMode and Configuration.UI_MODE_NIGHT_MASK) {
        Configuration.UI_MODE_NIGHT_YES -> true
        Configuration.UI_MODE_NIGHT_NO -> false
        else -> null
    }
}

private const val EXTRA_UI_MODE = "uiMode"
private const val TAG = "SeasonalThemeRepaint"

@Singleton
class ThemeReceiver @Inject constructor(
    @param:ApplicationContext private val context: Context,
    systemNightMode: SystemNightMode,
    repainter: SeasonalThemeRepaint,
    eventLog: ThemeEventLog,
    clock: Clock
) {
    private val watch = ThemeWatch(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        systemNightMode::isActive,
        repainter,
        eventLog,
        clock::millis
    )
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val dark = intent.reportedDark()
            Log.i(TAG, "source=${ThemeSource.BROADCAST} dark=$dark extras=${intent.extras?.keySet()}")
            if (dark != null) watch.onConfigurationChanged(dark, ThemeSource.BROADCAST)
            else watch.onConfigurationChanged(ThemeSource.BROADCAST)
        }
    }

    private val callbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) =
            onConfigurationChanged(newConfig, ThemeSource.COMPONENT_CALLBACKS)

        override fun onTrimMemory(level: Int) = Unit

        @Deprecated("Memory pressure arrives through onTrimMemory")
        override fun onLowMemory() = Unit
    }

    fun register() {
        if (registered) return
        registered = true
        watch.start()
        context.registerComponentCallbacks(callbacks)
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    fun onConfigurationChanged(newConfig: Configuration, source: ThemeSource = ThemeSource.LIVE_SERVICE) {
        val dark = newConfig.isDark()
        Log.i(TAG, "source=$source dark=$dark")
        watch.onConfigurationChanged(dark, source)
    }
}
