package io.github.shaonialife.cardeck.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bug B (8T, 23:25:31.79, dumpsys wifi): Das Auto-WLAN war als System-Netz gespeichert und als
 * NO_INTERNET_PERMANENT markiert → WifiNetworkSelector „Current connected network is not sufficient“
 * → CMD_START_CONNECT „LAGER“ → Video-Abbruch. Während CarDeck über die System-Verbindung am Auto-WLAN
 * hängt, wird die automatische Netzwahl pausiert und am Sitzungsende wiederhergestellt.
 */
class WifiSelectionPinTest {
    @Test
    fun pinOnlyWhenSystemIsOnCarSsid() {
        assertTrue(WifiSelectionPin.shouldPin(systemSsid = "BMW83593 CarPlay", carSsid = "BMW83593 CarPlay"))
        assertFalse(WifiSelectionPin.shouldPin(systemSsid = "LAGER", carSsid = "BMW83593 CarPlay"))
        assertFalse(WifiSelectionPin.shouldPin(systemSsid = null, carSsid = "BMW83593 CarPlay"))
        assertFalse(WifiSelectionPin.shouldPin(systemSsid = "", carSsid = ""))
    }

    @Test
    fun commandsDisableAndRestoreNetworkSelection() {
        assertEquals("cmd wifi set-network-selection-config disabled disabled -a 2", WifiSelectionPin.PIN_COMMAND)
        assertEquals("cmd wifi set-network-selection-config enabled enabled -a 0", WifiSelectionPin.UNPIN_COMMAND)
    }

    @Test
    fun pinStateIsIdempotent() {
        WifiSelectionPin.reset()
        assertTrue(WifiSelectionPin.markPinned())
        assertFalse(WifiSelectionPin.markPinned())
        assertTrue(WifiSelectionPin.markUnpinned())
        assertFalse(WifiSelectionPin.markUnpinned())
    }
}

/**
 * 8T 23:25:33: Nach Verlust des Auto-WLANs meldete der weiter registrierte requestNetwork-Callback das
 * Haus-WLAN (Netz 107) per onAvailable → CarDeck band den Prozess daran („已绑定当前WiFi网络 107“).
 * Nur die erste Verfügbarkeit (das Auto-WLAN, auf das gebunden werden sollte) wird gebunden.
 */
class BindCurrentWifiPolicyTest {
    @Test
    fun firstAvailableIsBound() {
        assertTrue(WifiCarPlayConnector.shouldBindOnAvailable(alreadyReported = false))
    }

    @Test
    fun laterAvailableAfterLossIsIgnored() {
        assertFalse(WifiCarPlayConnector.shouldBindOnAvailable(alreadyReported = true))
    }
}
