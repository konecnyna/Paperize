package com.anthonyla.paperize.domain.model

import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime

enum class RotationCadence { INTERVAL, DAILY_PAIR }

val SLOT_QUIET_PERIOD: Duration = Duration.ofMinutes(2)

data class DailyPair(
    val dayAt: LocalTime = LocalTime.of(7, 0),
    val nightAt: LocalTime = LocalTime.of(21, 0)
) {
    fun nextSlot(now: ZonedDateTime, quiet: Duration = Duration.ZERO): ZonedDateTime {
        val earliest = now.plus(quiet)
        return (0L..2L).asSequence()
            .flatMap { days -> listOf(dayAt, nightAt).map { ZonedDateTime.of(now.toLocalDate().plusDays(days), it, now.zone) } }
            .filter { it.isAfter(earliest) }
            .min()
    }
}
