package com.anthonyla.paperize.service.theme

import com.anthonyla.paperize.core.ScreenType

private const val REPAINTED = "repainted:"
private const val NO_SEASONAL_ALBUM = "skipped:no-seasonal-album:"
private const val SEPARATOR = ","
private const val NONE = "none"

data class ThemeEvent(
    val at: Long,
    val dark: Boolean,
    val outcome: ThemeOutcome,
    val sources: Set<ThemeSource> = emptySet()
)

sealed interface ThemeOutcome {
    val code: String

    data class Repainted(val screens: Set<ScreenType>) : ThemeOutcome {
        override val code get() = REPAINTED + screens.joinToString(SEPARATOR)
    }

    data object NoChange : ThemeOutcome {
        override val code = "skipped:no-change"
    }

    data object NoFlip : ThemeOutcome {
        override val code = "skipped:no-flip"
    }

    data object NightAwareOff : ThemeOutcome {
        override val code = "skipped:night-aware-off"
    }

    data object ChangerOff : ThemeOutcome {
        override val code = "skipped:changer-off"
    }

    data class NoSeasonalAlbum(val albumIds: List<String>) : ThemeOutcome {
        override val code get() = NO_SEASONAL_ALBUM + albumIds.joinToString(SEPARATOR).ifEmpty { NONE }
    }

    companion object {
        fun parse(code: String): ThemeOutcome? = when {
            code.startsWith(REPAINTED) ->
                Repainted(items(code.removePrefix(REPAINTED)).mapTo(LinkedHashSet(), ScreenType::fromString))
            code.startsWith(NO_SEASONAL_ALBUM) -> NoSeasonalAlbum(items(code.removePrefix(NO_SEASONAL_ALBUM)) - NONE)
            else -> listOf(NoChange, NoFlip, NightAwareOff, ChangerOff).find { it.code == code }
        }

        private fun items(text: String) = text.split(SEPARATOR).filter { it.isNotEmpty() }
    }
}
