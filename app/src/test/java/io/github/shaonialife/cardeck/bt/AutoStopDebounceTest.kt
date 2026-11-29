package io.github.shaonialife.cardeck.bt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * ACL-Entprellung (kopfloser Betrieb): Nach erfolgreichem CarPlay-Aufbau beendet ein ACL-Disconnect
 * die Sitzung erst nach einer Karenzzeit – und nur, wenn das Zielgerät in der Zwischenzeit nicht
 * wieder verbunden hat (kurzes HFP-/ACL-Wackeln ≠ Aussteigen).
 */
class AutoStopDebounceTest {
    @Before
    fun setUp() {
        AutoStopPolicy.onConnectionStarted()
        AutoStopPolicy.onCarPlayEstablished()
    }

    @Test
    fun disconnectWithoutReconnect_stopsAfterGrace() {
        val token = AutoStopPolicy.beginStopGrace()
        assertTrue(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true))
    }

    @Test
    fun reconnectWithinGrace_cancelsStop() {
        val token = AutoStopPolicy.beginStopGrace()
        AutoStopPolicy.onAclConnected()
        assertFalse(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true))
    }

    @Test
    fun sessionAlreadyEnded_noStop() {
        val token = AutoStopPolicy.beginStopGrace()
        assertFalse(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = false))
    }

    @Test
    fun newConnectionRoundDuringGrace_noStop() {
        val token = AutoStopPolicy.beginStopGrace()
        AutoStopPolicy.onConnectionStarted()
        assertFalse(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true))
    }

    @Test
    fun graceIsSeveralSeconds() {
        assertTrue(AutoStopPolicy.STOP_GRACE_MS in 5_000L..30_000L)
    }
}

/**
 * 8T 2026-11-29 12:17–12:22 (logs/2026-11-29_8t-overnight/): Der BMW trennt BT-ACL während WLAN-CarPlay
 * regulär. Mit Auto-Verbinden beendete die 10-s-Karenz deshalb laufende Sitzungen (12:22:21.966
 * „宽限期内车机未重连——收起会话“ ohne vorheriges EOF). Läuft der Video-Stream, ist das kein Aussteigen.
 */
class AutoStopStreamingTest {
    @Before
    fun setUp() {
        AutoStopPolicy.onConnectionStarted()
        AutoStopPolicy.onCarPlayEstablished()
    }

    @Test
    fun aclDropWhileStreaming_isIgnored() {
        org.junit.Assert.assertEquals(
            AutoStopPolicy.Decision.IGNORE_STREAMING,
            AutoStopPolicy.decide(sessionRunning = true, establishedThisRound = true, streaming = true),
        )
    }

    @Test
    fun graceExpiryWhileStreaming_doesNotStop() {
        val token = AutoStopPolicy.beginStopGrace()
        assertFalse(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true, streaming = true))
    }

    @Test
    fun graceExpiryAfterStreamEnded_stops() {
        val token = AutoStopPolicy.beginStopGrace()
        assertTrue(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true, streaming = false))
    }
}
