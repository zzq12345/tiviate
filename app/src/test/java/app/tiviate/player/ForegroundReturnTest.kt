package app.tiviate.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundReturnTest {
    private fun refresh(
        awayMs: Long = 60_000,
        played: Boolean = true,
        isArchive: Boolean = false,
        isVod: Boolean = false,
        isFilm: Boolean = false,
        hasDrm: Boolean = false,
        isDash: Boolean = false,
        isPaused: Boolean = false,
        rewound: Boolean = false,
        recovering: Boolean = false,
        codecFallback: Boolean = false,
    ) = shouldRefreshLiveOnForeground(
        awayMs, played, isArchive, isVod, isFilm, hasDrm, isDash,
        isPaused, rewound, recovering, codecFallback,
    )

    /** GitHub #214: live TV that played on out of sight for a while rejoins the live edge on return. */
    @Test
    fun liveAfterAWhileAwayRefreshes() {
        assertTrue(refresh())
        assertTrue(refresh(awayMs = FOREGROUND_REFRESH_AWAY_MS))
    }

    /** A dialog, the notification shade or a quick switch must not reload the channel. */
    @Test
    fun shortInterruptionsKeepPlaying() {
        assertFalse(refresh(awayMs = 0))
        assertFalse(refresh(awayMs = FOREGROUND_REFRESH_AWAY_MS - 1))
    }

    /** DASH, DRM, archive/catch-up and films keep their settled path exactly as it was. */
    @Test
    fun dashDrmArchiveAndFilmsAreUntouched() {
        assertFalse(refresh(isDash = true))
        assertFalse(refresh(hasDrm = true))
        assertFalse(refresh(isArchive = true))
        assertFalse(refresh(isVod = true))
        assertFalse(refresh(isFilm = true))
    }

    /** A pause or a deliberate rewind keeps its place; recovery and the software fallback are left alone. */
    @Test
    fun pausedRewoundRecoveringAndFallbackAreLeftAlone() {
        assertFalse(refresh(isPaused = true))
        assertFalse(refresh(rewound = true))
        assertFalse(refresh(recovering = true))
        assertFalse(refresh(codecFallback = true))
        // A channel freshly retuned on return has not pictured yet: never restarted twice.
        assertFalse(refresh(played = false))
    }
}
