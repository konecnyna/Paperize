package com.anthonyla.paperize.presentation.screens.album_view

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.anthonyla.paperize.domain.model.isSeasonalAlbum
import com.anthonyla.paperize.domain.repository.SeasonalRepository
import com.anthonyla.paperize.presentation.common.navigation.AlbumRoute
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

data class SeasonalAlbumInfo(val candidates: Int, val lastSearchAt: Long?)

@HiltViewModel
class SeasonalAlbumViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    seasonal: SeasonalRepository
) : ViewModel() {
    private val albumId = savedStateHandle.toRoute<AlbumRoute>().albumId

    val info: StateFlow<SeasonalAlbumInfo?> = if (isSeasonalAlbum(albumId)) {
        combine(seasonal.countCandidates(albumId), seasonal.getDailySearchAt(albumId), ::SeasonalAlbumInfo)
    } else {
        flowOf(null)
    }.stateWhileSubscribed(viewModelScope, null)
}
