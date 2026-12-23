package com.anthonyla.paperize.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class SeasonalRuleTest {
    private var nextId = 0
    private val defaults = defaultSeasonalRules { "rule${nextId++}" }

    private fun winner(date: String, rules: List<SeasonalRule> = defaults) =
        rules.winnerOn(LocalDate.parse(date))?.query

    private fun rule(query: String, from: String, to: String, priority: Int = 0) =
        SeasonalRule(query, query, parseRuleDay(from)!!, parseRuleDay(to)!!, priority)

    @Test fun `single-day rule wins only on its day`() {
        assertEquals("spring flowers", winner("2027-04-19"))
        assertEquals("cannabis leaf", winner("2027-04-20"))
        assertEquals("spring flowers", winner("2027-04-21"))
    }

    @Test fun `year-wrapping rule covers the day before New Year's Eve through New Year's Day`() {
        assertEquals("christmas lights", winner("2026-12-26"))
        assertEquals("snowy winter landscape", winner("2026-12-29"))
        assertEquals("new year fireworks", winner("2026-12-30"))
        assertEquals("new year fireworks", winner("2026-12-31"))
        assertEquals("new year fireworks", winner("2027-01-01"))
        assertEquals("snowy winter landscape", winner("2027-01-02"))
    }

    @Test fun `holiday overrides the season it sits inside`() {
        assertEquals("snowy winter landscape", winner("2026-12-19"))
        assertEquals("christmas lights", winner("2026-12-20"))
        assertEquals("fourth of july fireworks", winner("2027-07-03"))
        assertEquals("summer beach", winner("2027-07-05"))
    }

    @Test fun `narrower window wins over higher priority, then priority breaks a tie`() {
        val wideHigh = rule("wide", "12-01", "12-31", priority = 50)
        val narrowLow = rule("narrow", "12-20", "12-26", priority = 1)
        assertEquals("narrow", winner("2026-12-22", listOf(wideHigh, narrowLow)))
        val sameWindowHigh = rule("same high", "12-20", "12-26", priority = 9)
        assertEquals("same high", winner("2026-12-22", listOf(narrowLow, sameWindowHigh)))
    }

    @Test fun `Feb 29 stays winter and a Feb 29 rule is harmless in other years`() {
        assertEquals("snowy winter landscape", winner("2028-02-29"))
        assertEquals("spring flowers", winner("2028-03-01"))
        val leapDay = rule("leap day", "02-29", "02-29", priority = 5)
        assertEquals("leap day", winner("2028-02-29", defaults + leapDay))
        assertEquals("snowy winter landscape", winner("2027-02-28", defaults + leapDay))
        assertEquals(1L, leapDay.lengthDays)
    }

    @Test fun `with no matching rule the most recent base season carries on`() {
        val withoutSummer = defaults.filterNot { it.query == "summer beach" }
        assertEquals("spring flowers", winner("2027-08-15", withoutSummer))
        assertEquals("fourth of july fireworks", winner("2027-07-04", withoutSummer))
        assertNull(winner("2027-08-15", defaults.map { it.copy(enabled = false) }))
    }

    @Test fun `days since a window ended count across New Year`() {
        val christmas = defaults.first { it.query == "christmas lights" }
        assertEquals(0L, christmas.daysSinceEnded(LocalDate.parse("2026-12-24")))
        assertEquals(8L, christmas.daysSinceEnded(LocalDate.parse("2027-01-03")))
    }
}
