package com.anthonyla.paperize.service.theme

import com.anthonyla.paperize.core.ScreenType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeEventTest {
    private val outcomes = listOf(
        ThemeOutcome.Repainted(setOf(ScreenType.LIVE)),
        ThemeOutcome.Repainted(setOf(ScreenType.HOME, ScreenType.LOCK)),
        ThemeOutcome.NoChange,
        ThemeOutcome.NoFlip,
        ThemeOutcome.NightAwareOff,
        ThemeOutcome.ChangerOff,
        ThemeOutcome.NoSeasonalAlbum(listOf("family")),
        ThemeOutcome.NoSeasonalAlbum(emptyList())
    )

    @Test fun `every outcome has the code the brief names`() {
        assertEquals(
            listOf(
                "repainted:LIVE", "repainted:HOME,LOCK", "skipped:no-change", "skipped:no-flip",
                "skipped:night-aware-off", "skipped:changer-off", "skipped:no-seasonal-album:family",
                "skipped:no-seasonal-album:none"
            ),
            outcomes.map { it.code }
        )
    }

    @Test fun `every outcome reads back from its stored code`() {
        assertEquals(outcomes, outcomes.map { ThemeOutcome.parse(it.code) })
    }

    @Test fun `an unknown stored code reads as nothing`() = assertNull(ThemeOutcome.parse("bogus"))

    @Test fun `a no-change skip does not hide the last flip in the same direction`() {
        val event = ThemeEvent(0, dark = true, outcome = ThemeOutcome.NoChange)
        assertFalse(shouldPersist(event, lastDark = true))
        assertTrue(shouldPersist(event, lastDark = false))
        assertTrue(shouldPersist(event, lastDark = null))
        assertTrue(shouldPersist(event.copy(outcome = ThemeOutcome.NoFlip), lastDark = true))
    }
}
