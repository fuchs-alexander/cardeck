package io.github.shaonialife.cardeck.net

/**
 * Automatische WLAN-Netzwahl pausieren, solange CarDeck über die **System**-Verbindung am Auto-WLAN hängt.
 *
 * Hintergrund (2026-11-28, OnePlus 8T): Ist das Auto-WLAN als System-Netz gespeichert (früherer
 * connect-network-Fallback oder manuell), nutzt CarDeck die bestehende System-Verbindung
 * („快速兜底“). Das Auto-WLAN hat kein Internet → `NETWORK_SELECTION_DISABLED_NO_INTERNET_PERMANENT`,
 * der WifiNetworkSelector meldet „Current connected network is not sufficient“ und wechselt beim
 * nächsten Scan in ein gespeichertes Netz mit Internet (Haus-WLAN) – das Video bricht ab.
 * `set-network-selection-config disabled disabled -a 2` schaltet Sufficiency-Check (Display an/aus)
 * und Netzwahl im verbundenen Zustand ab; Sitzungsende stellt die AOSP-Standardwerte wieder her.
 * App-eigene Netze (WifiNetworkSpecifier) brauchen das nicht.
 */
object WifiSelectionPin {
    const val PIN_COMMAND = "cmd wifi set-network-selection-config disabled disabled -a 2"
    const val UNPIN_COMMAND = "cmd wifi set-network-selection-config enabled enabled -a 0"

    @Volatile
    private var pinned = false

    fun shouldPin(
        systemSsid: String?,
        carSsid: String,
    ): Boolean = !systemSsid.isNullOrEmpty() && systemSsid == carSsid

    /** true = Zustand gewechselt (Kommando ausführen), false = war schon gepinnt. */
    @Synchronized
    fun markPinned(): Boolean {
        if (pinned) return false
        pinned = true
        return true
    }

    /** true = Zustand gewechselt (Kommando ausführen), false = war nicht gepinnt. */
    @Synchronized
    fun markUnpinned(): Boolean {
        if (!pinned) return false
        pinned = false
        return true
    }

    @Synchronized
    fun reset() {
        pinned = false
    }
}
