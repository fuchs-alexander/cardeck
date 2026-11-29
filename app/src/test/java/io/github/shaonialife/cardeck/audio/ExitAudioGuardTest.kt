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
    fun pausesAndTakesFocusBeforeReleasingRoute() {
        val calls = mutableListOf<String>()
        val paused =
            ExitAudioGuard.releaseRoute(
                captureActive = true,
                pauseMedia = { calls += "pause" },
                takeFocus = { calls += "focus" },
                stopCapture = { calls += "stop" },
            )
        assertEquals(listOf("pause", "focus", "stop"), calls)
        assertEquals(true, paused)
    }

    @Test
    fun noCaptureNoPause() {
        val calls = mutableListOf<String>()
        val paused =
            ExitAudioGuard.releaseRoute(false, { calls += "pause" }, { calls += "focus" }, { calls += "stop" })
        assertEquals(listOf("stop"), calls)
        assertEquals(false, paused)
    }

    @Test
    fun pauseFailureStillStopsCapture() {
        val calls = mutableListOf<String>()
        ExitAudioGuard.releaseRoute(
            true,
            { throw IllegalStateException("x") },
            { calls += "focus" },
            { calls += "stop" },
        )
        assertEquals(listOf("focus", "stop"), calls)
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
