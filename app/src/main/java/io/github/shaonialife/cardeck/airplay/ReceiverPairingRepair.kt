package io.github.shaonialife.cardeck.airplay

/**
 * Selbstheilung bei Pairing-Identitätswechsel der Head-Unit (BMW NBT EVO, 2026-11-28/29: drei `pi`-Wechsel).
 *
 * Bedingung: pair-verify meldet `SignatureVerifyFailed` **und** die aktuelle HU-`pi` (mDNS-TXT) weicht vom
 * gespeicherten `receiverId` ab. Dann nur `receiverId:<key>`/`receiverPub:<key>` dieses Empfängers löschen
 * und einmal pro Verbindungsrunde ein frisches Pair-Setup versuchen. Eigene Identität (`privateKey`,
 * `pairingId`) wird nie angefasst.
 */
object ReceiverPairingRepair {
    /** Zuletzt per mDNS gesehene HU-`pi` mit Host (CarPlayServiceBrowser, akzeptierte Endpunkte). */
    @Volatile
    private var lastSeen: Pair<String, String>? = null

    fun notePi(
        pi: String,
        host: String?,
    ) {
        if (host.isNullOrBlank()) return
        lastSeen = host.trim() to pi
    }

    /** `pi` nur, wenn sie vom aktuell verbundenen Empfänger-Host stammt (kein fremdes AirPlay-Gerät im Netz). */
    fun piForHost(host: String?): String? {
        val seen = lastSeen ?: return null
        if (host.isNullOrBlank()) return null
        return seen.second.takeIf { seen.first == host.trim() }
    }

    fun shouldRepair(
        errorMessage: String,
        storedReceiverId: String?,
        currentPi: String?,
        alreadyUsed: Boolean,
    ): Boolean =
        !alreadyUsed &&
            errorMessage.contains("SignatureVerifyFailed") &&
            !storedReceiverId.isNullOrBlank() &&
            !currentPi.isNullOrBlank() &&
            !storedReceiverId.trim().equals(currentPi.trim(), ignoreCase = true)

    fun piFromTxt(attributes: Map<String, ByteArray?>): String? =
        attributes["pi"]
            ?.toString(Charsets.UTF_8)
            ?.trimEnd { it.code == 0 }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun keysToRemove(receiverKey: String): List<String> = listOf("receiverId:$receiverKey", "receiverPub:$receiverKey")
}
