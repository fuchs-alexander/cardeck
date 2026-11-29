package io.github.shaonialife.cardeck.bt

/**
 * Abbruch-Flag der Verbindungsrunde (`SessionController.connectCancelled`) mit Herkunft.
 *
 * Zwei Quellen: Nutzer bricht ab (endgültig bis zum nächsten „Verbinden“) oder die BT-Verbindung schließt
 * während des Aufbaus (nur diese Runde). Letzteres muss verfallen, sobald eine neue Runde belegt ist
 * (neues 0x5703) oder die Sitzung trotzdem steht – sonst verwirft der WLAN-Beitritt jede spätere Runde
 * still (8T, 2026-11-29: CarPlay nach HU-Neustart nicht wieder aufgebaut).
 */
object ConnectCancelState {
    @Volatile
    private var byUser = false

    @Volatile
    private var byLinkClose = false

    val cancelled: Boolean get() = byUser || byLinkClose

    /** „Verbinden“ (manuell oder Auto-Start): alles zurück. */
    fun onConnectionStarted() {
        byUser = false
        byLinkClose = false
    }

    fun onUserCancel() {
        byUser = true
    }

    fun onLinkClosedDuringSetup() {
        byLinkClose = true
    }

    /** Neue Runde belegt (neues 0x5703 / neuer Endpunkt): Link-Close-Abbruch der alten Runde verfällt. */
    fun onNewRoundEvidence() {
        byLinkClose = false
    }

    /** Sitzung steht trotz Link-Close (Tunnel-iAP2 über WLAN): Abbruch verfällt. */
    fun onStreamingEstablished() {
        byLinkClose = false
    }
}
