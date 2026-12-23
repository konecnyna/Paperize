package com.anthonyla.paperize.domain.model

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

data class NightWindow(val start: LocalTime, val end: LocalTime) {
    operator fun contains(time: LocalTime): Boolean = when {
        start == end -> false
        start < end -> time >= start && time < end
        else -> time >= start || time < end
    }

    companion object {
        val DEFAULT = NightWindow(LocalTime.of(21, 0), LocalTime.of(7, 0))
    }
}

data class NightSettings(
    val nightAware: Boolean = true,
    val window: NightWindow = NightWindow.DEFAULT,
    val keepSeasonalUnaltered: Boolean = true
)

fun isNight(systemDarkMode: Boolean, time: LocalTime, window: NightWindow): Boolean =
    systemDarkMode || time in window

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(ResolverStyle.STRICT)

fun parseClockTime(text: String): LocalTime? = try {
    LocalTime.parse(text.trim(), clockFormat)
} catch (_: DateTimeParseException) {
    null
}

fun LocalTime.toClockText(): String = format(clockFormat)
