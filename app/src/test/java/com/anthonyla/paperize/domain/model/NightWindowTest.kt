package com.anthonyla.paperize.domain.model

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightWindowTest {
    private fun at(text: String) = LocalTime.parse(text)

    @Test fun `the default window crosses midnight from 21_00 to 07_00`() {
        val window = NightWindow.DEFAULT
        listOf("21:00", "23:59", "00:00", "03:30", "06:59").forEach { assertTrue(it, at(it) in window) }
        listOf("07:00", "12:00", "20:59").forEach { assertFalse(it, at(it) in window) }
    }

    @Test fun `a window inside one day covers only its own hours`() {
        val window = NightWindow(at("13:00"), at("15:00"))
        assertTrue(at("14:00") in window)
        assertFalse(at("15:00") in window)
        assertFalse(at("02:00") in window)
    }

    @Test fun `a window that starts where it ends never triggers`() {
        assertFalse(at("21:00") in NightWindow(at("21:00"), at("21:00")))
    }

    @Test fun `dark mode alone makes it night, even at noon`() {
        assertTrue(NightSettings().isNightAt(systemDarkMode = true, time = at("12:00")))
    }

    @Test fun `the clock window alone no longer makes it night in light mode`() {
        assertFalse(NightSettings().isNightAt(systemDarkMode = false, time = at("22:15")))
        assertFalse(NightSettings().isNightAt(systemDarkMode = false, time = at("05:00")))
    }

    @Test fun `the window counting as night is off by default`() {
        assertFalse(NightSettings().windowCountsAsNight)
    }

    @Test fun `with the window counting as night the clock makes it night again in light mode`() {
        val settings = NightSettings(windowCountsAsNight = true)
        assertTrue(settings.isNightAt(systemDarkMode = false, time = at("22:15")))
        assertTrue(settings.isNightAt(systemDarkMode = false, time = at("05:00")))
        assertFalse(settings.isNightAt(systemDarkMode = false, time = at("12:00")))
    }

    @Test fun `light mode is day at any hour`() {
        listOf("00:00", "12:00", "21:30").forEach {
            assertFalse(it, NightSettings().isNightAt(systemDarkMode = false, time = at(it)))
        }
    }

    @Test fun `turning dark wallpapers off keeps the day pool even in dark mode`() {
        assertFalse(NightSettings(nightAware = false).isNightAt(systemDarkMode = true, time = at("23:00")))
    }

    @Test fun `night times are read and written as HH_mm`() {
        assertEquals(at("21:00"), parseClockTime(" 21:00 "))
        assertNull(parseClockTime("9:00"))
        assertNull(parseClockTime("24:00"))
        assertEquals("07:05", at("07:05").toClockText())
    }
}
