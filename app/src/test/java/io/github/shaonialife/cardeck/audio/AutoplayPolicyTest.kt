package io.github.shaonialife.cardeck.audio

import io.github.shaonialife.cardeck.audio.AutoplayPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

/** „Musik beim Einsteigen fortsetzen“ wie beim iPhone. */
class AutoplayPolicyTest {
    private val h = 3_600_000L
    private val base =
        AutoplayPolicy.Input(
            enabled = true,
            lastEnd = AutoplayPolicy.LastEnd(playing = true, endedAtMs = 0L, packageName = "com.spotify.music"),
            nowMs = 10 * h,
            inCall = false,
            retentionReconnect = false,
            alreadyPlaying = false,
        )

    @Test
    fun resumesAfterOvernightParking() {
        assertEquals(Decision.PLAY, AutoplayPolicy.decide(base))
        assertEquals(Decision.PLAY, AutoplayPolicy.decide(base.copy(nowMs = 17 * h)))
    }

    @Test
    fun notAfterWindow() {
        assertEquals(Decision.SKIP_TOO_OLD, AutoplayPolicy.decide(base.copy(nowMs = AutoplayPolicy.WINDOW_MS + 1)))
    }

    @Test
    fun notIfUserHadPausedOrNothingKnown() {
        assertEquals(Decision.SKIP_WAS_PAUSED, AutoplayPolicy.decide(base.copy(lastEnd = base.lastEnd!!.copy(playing = false))))
        assertEquals(Decision.SKIP_NO_HISTORY, AutoplayPolicy.decide(base.copy(lastEnd = null)))
    }

    @Test
    fun notDuringCallOrWhenDisabled() {
        assertEquals(Decision.SKIP_IN_CALL, AutoplayPolicy.decide(base.copy(inCall = true)))
        assertEquals(Decision.SKIP_DISABLED, AutoplayPolicy.decide(base.copy(enabled = false)))
    }

    @Test
    fun noDoublePlay() {
        // Retention-Reconnect übernimmt das bestehende Resume
        assertEquals(Decision.SKIP_RETENTION, AutoplayPolicy.decide(base.copy(retentionReconnect = true)))
        assertEquals(Decision.SKIP_ALREADY_PLAYING, AutoplayPolicy.decide(base.copy(alreadyPlaying = true)))
    }

    @Test
    fun lastEndRoundTripsThroughStrings() {
        val e = AutoplayPolicy.LastEnd(true, 123L, "app.morphe.android.youtube")
        assertEquals(e, AutoplayPolicy.LastEnd.decode(e.encode()))
        assertEquals(null, AutoplayPolicy.LastEnd.decode("garbage"))
        assertEquals(null, AutoplayPolicy.LastEnd.decode(null))
    }
}
