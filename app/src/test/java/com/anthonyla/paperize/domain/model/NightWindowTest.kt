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
        assertTrue(isNight(systemDarkMode = true, time = at("12:00"), window = NightWindow.DEFAULT))
    }

    @Test fun `the clock alone makes it night in light mode`() {
        assertTrue(isNight(systemDarkMode = false, time = at("22:15"), window = NightWindow.DEFAULT))
        assertTrue(isNight(systemDarkMode = false, time = at("05:00"), window = NightWindow.DEFAULT))
    }

    @Test fun `light mode outside the window is day`() {
        assertFalse(isNight(systemDarkMode = false, time = at("12:00"), window = NightWindow.DEFAULT))
    }

    @Test fun `night times are read and written as HH_mm`() {
        assertEquals(at("21:00"), parseClockTime(" 21:00 "))
        assertNull(parseClockTime("9:00"))
        assertNull(parseClockTime("24:00"))
        assertEquals("07:05", at("07:05").toClockText())
    }
}
