package com.anthonyla.paperize.presentation.screens.album_view

import android.text.format.DateUtils
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import com.anthonyla.paperize.R

@Composable
fun SeasonalAlbumHeader(info: SeasonalAlbumInfo, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val text = info.lastSearchAt?.let { at ->
        val searched = DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
        pluralStringResource(R.plurals.album_candidates_searched, info.candidates, info.candidates, searched)
    } ?: pluralStringResource(R.plurals.album_candidates_never_searched, info.candidates, info.candidates)
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}
