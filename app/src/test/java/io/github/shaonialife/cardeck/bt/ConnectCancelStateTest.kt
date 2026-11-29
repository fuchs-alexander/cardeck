package io.github.shaonialife.cardeck.bt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 8T 2026-11-29 (logs/2026-11-29_12-06_8t-hu-restart): onSenderLinkClosed setzte beim Retention-Reconnect
 * (23:57:44) „abgebrochen“, die Sitzung lief trotzdem – das Flag blieb stehen. Nach dem HU-Neustart
 * verwarf autoJoinCarWifi jeden WLAN-Beitritt still → HU-Abbruch nach 60 s, iDrive-Fehler.
 */
class ConnectCancelStateTest {
    @Before
    fun setUp() = ConnectCancelState.onConnectionStarted()

    @Test
    fun linkClosedCancelIsClearedByNewCredentials() {
        ConnectCancelState.onLinkClosedDuringSetup()
        assertTrue(ConnectCancelState.cancelled)
        ConnectCancelState.onNewRoundEvidence()
        assertFalse(ConnectCancelState.cancelled)
    }

    @Test
    fun linkClosedCancelIsClearedWhenStreamingEstablished() {
        ConnectCancelState.onLinkClosedDuringSetup()
        ConnectCancelState.onStreamingEstablished()
        assertFalse(ConnectCancelState.cancelled)
    }

    @Test
    fun userCancelSurvivesNewRoundEvidence() {
        ConnectCancelState.onUserCancel()
        ConnectCancelState.onNewRoundEvidence()
        ConnectCancelState.onStreamingEstablished()
        assertTrue(ConnectCancelState.cancelled)
    }

    @Test
    fun newConnectionClearsEverything() {
        ConnectCancelState.onUserCancel()
        ConnectCancelState.onConnectionStarted()
        assertFalse(ConnectCancelState.cancelled)
    }
}
