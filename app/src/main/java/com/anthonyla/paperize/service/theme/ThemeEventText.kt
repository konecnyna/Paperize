package com.anthonyla.paperize.service.theme

import android.content.Context
import android.text.format.DateFormat
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.ScreenType
import java.util.Date

fun themeEventText(context: Context, event: ThemeEvent): String = context.getString(
    R.string.theme_last_event,
    DateFormat.getTimeFormat(context).format(Date(event.at)),
    context.getString(if (event.dark) R.string.theme_to_dark else R.string.theme_to_light),
    outcomeText(context, event.outcome)
)

private fun outcomeText(context: Context, outcome: ThemeOutcome): String = when (outcome) {
    is ThemeOutcome.Repainted ->
        context.getString(R.string.theme_repainted, outcome.screens.joinToString { context.getString(screenName(it)) })
    ThemeOutcome.NoChange -> context.getString(R.string.theme_skipped_no_change)
    ThemeOutcome.NoFlip -> context.getString(R.string.theme_skipped_no_flip)
    ThemeOutcome.NightAwareOff -> context.getString(R.string.theme_skipped_night_aware_off)
    ThemeOutcome.ChangerOff -> context.getString(R.string.theme_skipped_changer_off)
    is ThemeOutcome.NoSeasonalAlbum ->
        if (outcome.albumIds.isEmpty()) context.getString(R.string.theme_skipped_no_album)
        else context.getString(R.string.theme_skipped_no_seasonal_album, outcome.albumIds.joinToString())
}

private fun screenName(screen: ScreenType): Int = when (screen) {
    ScreenType.HOME -> R.string.theme_screen_home
    ScreenType.LOCK -> R.string.theme_screen_lock
    ScreenType.BOTH -> R.string.theme_screen_both
    ScreenType.LIVE -> R.string.theme_screen_live
}
