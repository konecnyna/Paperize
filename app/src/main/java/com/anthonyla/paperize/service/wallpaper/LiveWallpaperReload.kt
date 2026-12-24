package com.anthonyla.paperize.service.wallpaper

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

enum class LiveReload { CHANGE, THEME }

@Singleton
class LiveWallpaperReload @Inject constructor() {
    private val _requests = MutableSharedFlow<LiveReload>(extraBufferCapacity = 1)
    val requests: SharedFlow<LiveReload> = _requests.asSharedFlow()

    fun request() {
        _requests.tryEmit(LiveReload.CHANGE)
    }

    fun requestKeepingTimer() {
        _requests.tryEmit(LiveReload.THEME)
    }
}
