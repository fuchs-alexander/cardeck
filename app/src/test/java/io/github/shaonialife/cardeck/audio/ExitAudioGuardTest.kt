package io.github.shaonialife.cardeck.audio

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 8T 2026-11-29 21:48:21 (logs/2026-11-29_21-52_8t-exit-loud-speaker): HU-EOF → SUBMIX-Aufnahme gestoppt →
 * Spotify fiel 0,2 s später auf den Handy-Lautsprecher (Port 3) und spielte 2 min mit 30/30 weiter.
 * Beim Sitzungsende muss Wiedergabe pausiert werden, BEVOR die Audio-Route freigegeben wird.
 */
class ExitAudioGuardTest {
    @Test
    fun pausesOnlyWhenMusicIsPlayingThenWaitsUntilStopped() {
        val calls = mutableListOf<String>()
        var playing = true
        var clock = 0L
        val paused =
            ExitAudioGuard.pauseBeforeRelease(
                isPlaying = { playing },
                pauseMedia = {
                    calls += "pause"
                    // Player hält erst nach 100 ms an
                },
                takeFocus = { calls += "focus" },
                waitMs = 300,
                now = { clock },
                sleep = { ms ->
                    clock += ms
                    if (clock >= 100) playing = false
                },
            )
        assertEquals(listOf("pause", "focus"), calls)
        assertEquals(true, paused)
        assertEquals(true, clock in 100..300)
    }

    @Test
    fun nothingPlayingNoPauseNoResumeMarker() {
        val calls = mutableListOf<String>()
        val paused =
            ExitAudioGuard.pauseBeforeRelease({ false }, { calls += "pause" }, { calls += "focus" }, 300, { 0L }, { })
        assertEquals(emptyList<String>(), calls)
        assertEquals(false, paused)
    }

    @Test
    fun waitIsBoundedWhenPlayerIgnoresPause() {
        var clock = 0L
        ExitAudioGuard.pauseBeforeRelease({ true }, { }, { }, 300, { clock }, { clock += it })
        assertEquals(true, clock in 300..400)
    }

    @Test
    fun pauseFailureDoesNotThrow() {
        val paused =
            ExitAudioGuard.pauseBeforeRelease({ true }, { throw IllegalStateException("x") }, { }, 0, { 0L }, { })
        assertEquals(true, paused)
    }
}

class RetentionResumeTest {
    @org.junit.Before
    fun reset() = ExitAudioGuard.clearResume()

    @Test
    fun resumesOnlyIfWePausedForRetention() {
        ExitAudioGuard.notePausedForRetention()
        assertEquals(true, ExitAudioGuard.consumeResume(retentionReconnect = true))
        // nur einmal
        assertEquals(false, ExitAudioGuard.consumeResume(retentionReconnect = true))
    }

    @Test
    fun noResumeWithoutOurPause() {
        assertEquals(false, ExitAudioGuard.consumeResume(retentionReconnect = true))
    }

    @Test
    fun noResumeOnFreshSessionAfterRetentionEnded() {
        ExitAudioGuard.notePausedForRetention()
        ExitAudioGuard.clearResume() // Retention abgelaufen / Nutzer trennt
        assertEquals(false, ExitAudioGuard.consumeResume(retentionReconnect = true))
    }

    @Test
    fun freshSessionDoesNotResumeAndClears() {
        ExitAudioGuard.notePausedForRetention()
        assertEquals(false, ExitAudioGuard.consumeResume(retentionReconnect = false))
        assertEquals(false, ExitAudioGuard.consumeResume(retentionReconnect = true))
    }
}
