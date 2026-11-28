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
