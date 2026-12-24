package com.anthonyla.paperize.domain.model

import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyPairTest {
    private val zone = ZoneId.of("America/New_York")
    private val pair = DailyPair()

    private fun at(text: String): ZonedDateTime = LocalDateTime.parse(text).atZone(zone)

    private fun runDay(start: ZonedDateTime, end: ZonedDateTime, awake: (ZonedDateTime) -> Boolean = { true }): List<ZonedDateTime> {
        val fired = mutableListOf<ZonedDateTime>()
        var due = pair.nextSlot(start)
        var now = start
        while (now.isBefore(end)) {
            now = now.plusMinutes(1)
            if (!now.isBefore(due) && awake(now)) {
                fired += now
                due = pair.nextSlot(now, SLOT_QUIET_PERIOD)
            }
        }
        return fired
    }

    @Test fun `the defaults are seven in the morning and nine at night`() {
        assertEquals(LocalTime.of(7, 0), pair.dayAt)
        assertEquals(LocalTime.of(21, 0), pair.nightAt)
    }

    @Test fun `over two days the screen changes at 07_00 and 21_00 and never in between`() {
        val fired = runDay(at("2026-12-24T00:00"), at("2026-12-26T00:00"))
        assertEquals(
            listOf(at("2026-12-24T07:00"), at("2026-12-24T21:00"), at("2026-12-25T07:00"), at("2026-12-25T21:00")),
            fired
        )
    }

    @Test fun `a slot missed while asleep fires once on waking, not once per missed slot`() {
        val asleep = at("2026-12-24T20:00")..at("2026-12-25T08:30")
        val fired = runDay(at("2026-12-24T12:00"), at("2026-12-25T22:00")) { it !in asleep }
        assertEquals(listOf(at("2026-12-25T08:31"), at("2026-12-25T21:00")), fired)
    }

    @Test fun `a change just before a slot pushes past it so the scheduler does not fire again within a minute`() {
        assertEquals(at("2026-12-25T07:00"), pair.nextSlot(at("2026-12-24T20:59"), SLOT_QUIET_PERIOD))
        assertEquals(at("2026-12-24T21:00"), pair.nextSlot(at("2026-12-24T20:57"), SLOT_QUIET_PERIOD))
    }

    @Test fun `edited times are honoured, in either order`() {
        val custom = DailyPair(dayAt = LocalTime.of(22, 30), nightAt = LocalTime.of(6, 15))
        assertEquals(at("2026-12-25T06:15"), custom.nextSlot(at("2026-12-24T23:00")))
        assertEquals(at("2026-12-24T22:30"), custom.nextSlot(at("2026-12-24T06:15")))
    }

    @Test fun `the next slot keeps local time across a daylight saving change`() {
        val beforeSpring = at("2026-03-07T22:00")
        val next = pair.nextSlot(beforeSpring)
        assertEquals(at("2026-03-08T07:00"), next)
        assertEquals(Duration.ofHours(8), Duration.between(beforeSpring, next))
    }
}
