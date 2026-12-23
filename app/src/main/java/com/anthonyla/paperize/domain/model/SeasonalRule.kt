package com.anthonyla.paperize.domain.model

import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit

/** Unsplash [query] shown from [from] to [to] inclusive; a window may cross New Year. */
data class SeasonalRule(
    val id: String,
    val query: String,
    val from: MonthDay,
    val to: MonthDay,
    val priority: Int,
    val enabled: Boolean = true
) {
    val albumId: String get() = SEASONAL_ALBUM_PREFIX + id

    fun covers(date: LocalDate): Boolean {
        val day = MonthDay.from(date)
        return if (from <= to) day in from..to else day >= from || day <= to
    }

    /** Measured in a leap year so a window ending on Feb 29 keeps its length. */
    val lengthDays: Long
        get() {
            val start = from.atYear(if (from <= to) LEAP_YEAR else LEAP_YEAR - 1)
            return ChronoUnit.DAYS.between(start, to.atYear(LEAP_YEAR)) + 1
        }

    /** Days since the window last ended on or before [date]; 0 while it covers [date]. */
    fun daysSinceEnded(date: LocalDate): Long {
        if (covers(date)) return 0
        val endThisYear = to.atYear(date.year)
        val lastEnd = if (endThisYear.isAfter(date)) to.atYear(date.year - 1) else endThisYear
        return ChronoUnit.DAYS.between(lastEnd, date)
    }

    private companion object {
        const val LEAP_YEAR = 2024
    }
}

const val SEASONAL_ALBUM_PREFIX = "seasonal-"

fun isSeasonalAlbum(albumId: String?): Boolean = albumId?.startsWith(SEASONAL_ALBUM_PREFIX) == true

private val precedence = compareBy<SeasonalRule> { it.lengthDays }
    .thenByDescending { it.priority }
    .thenBy { it.id }

/**
 * The narrowest enabled window covering [date] wins, then the higher priority. With no match,
 * the base layer (lowest priority) rule that covered the closest earlier day carries on.
 */
fun List<SeasonalRule>.winnerOn(date: LocalDate): SeasonalRule? {
    val enabled = filter { it.enabled }
    enabled.filter { it.covers(date) }.minWithOrNull(precedence)?.let { return it }
    val basePriority = enabled.minOfOrNull { it.priority } ?: return null
    val base = enabled.filter { it.priority == basePriority }
    return (1L..366L).firstNotNullOfOrNull { back ->
        base.filter { it.covers(date.minusDays(back)) }.minWithOrNull(precedence)
    }
}

fun MonthDay.toRuleText(): String = "%02d-%02d".format(monthValue, dayOfMonth)

/** Null unless [text] is a real MM-DD day, Feb 29 included. */
fun parseRuleDay(text: String): MonthDay? =
    runCatching { MonthDay.parse("--${text.trim()}") }.getOrNull()

/** Seeded on first run. Winter ends on Feb 29 so leap days stay in winter. */
fun defaultSeasonalRules(newId: () -> String): List<SeasonalRule> = listOf(
    Triple("snowy winter landscape", "12-01", "02-29") to 0,
    Triple("spring flowers", "03-01", "05-31") to 0,
    Triple("summer beach", "06-01", "08-31") to 0,
    Triple("autumn foliage", "09-01", "11-30") to 0,
    Triple("christmas lights", "12-20", "12-26") to 20,
    Triple("new year fireworks", "12-30", "01-01") to 20,
    Triple("fourth of july fireworks", "07-03", "07-04") to 20,
    Triple("birthday cake candles", "05-05", "05-05") to 20,
    Triple("cannabis leaf", "04-20", "04-20") to 20
).map { (window, priority) ->
    SeasonalRule(newId(), window.first, parseRuleDay(window.second)!!, parseRuleDay(window.third)!!, priority)
}
