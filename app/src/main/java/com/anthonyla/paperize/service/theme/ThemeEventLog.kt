package com.anthonyla.paperize.service.theme

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.anthonyla.paperize.di.SeasonalStore
import com.anthonyla.paperize.domain.platform.SystemNightMode
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val OUTCOME = stringPreferencesKey("theme_last_event")
private val AT = longPreferencesKey("theme_last_event_at")
private val DARK = booleanPreferencesKey("theme_last_event_dark")
private val SOURCES = stringPreferencesKey("theme_last_event_sources")

fun shouldPersist(event: ThemeEvent, lastDark: Boolean?): Boolean =
    event.outcome != ThemeOutcome.NoChange || lastDark != event.dark

@Singleton
class ThemeEventLog @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:SeasonalStore private val store: DataStore<Preferences>,
    private val systemNightMode: SystemNightMode
) : ThemeEventSink {
    val last: Flow<ThemeEvent?> = store.data.map { prefs ->
        val outcome = prefs[OUTCOME]?.let(ThemeOutcome::parse) ?: return@map null
        val sources = prefs[SOURCES].orEmpty().split(',').mapNotNullTo(LinkedHashSet()) { name ->
            ThemeSource.entries.find { it.name == name }
        }
        ThemeEvent(prefs[AT] ?: 0L, prefs[DARK] ?: false, outcome, sources)
    }

    override suspend fun record(event: ThemeEvent) {
        Log.i(TAG, themeEventText(context, event))
        Log.i(
            TAG,
            "theme_last_event=${event.outcome.code} dark=${event.dark} " +
                "sources=${event.sources.joinToString(",")} resourcesDark=${systemNightMode.isActive()}"
        )
        store.edit { prefs ->
            if (!shouldPersist(event, prefs[DARK].takeIf { prefs[OUTCOME] != null })) return@edit
            prefs[OUTCOME] = event.outcome.code
            prefs[AT] = event.at
            prefs[DARK] = event.dark
            prefs[SOURCES] = event.sources.joinToString(",") { it.name }
        }
    }

    private companion object {
        const val TAG = "SeasonalThemeRepaint"
    }
}
