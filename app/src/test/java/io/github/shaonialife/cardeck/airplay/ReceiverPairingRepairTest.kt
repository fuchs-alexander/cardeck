package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BMW NBT EVO wechselt seine Pairing-Identität (TXT `pi`) – 3× am 28./29.11. Danach scheitert pair-verify mit
 * SignatureVerifyFailed, weil der gespeicherte receiverId/receiverPub veraltet ist. Reparatur: nur diesen
 * Empfängereintrag verwerfen und einmal pro Runde neu pair-setup machen.
 */
class ReceiverPairingRepairTest {
    private val err = "Pairing(\"verify: SignatureVerifyFailed\")"

    @Test
    fun repairsWhenPiChanged() {
        assertTrue(
            ReceiverPairingRepair.shouldRepair(err, storedReceiverId = "b896d7b9-2686", currentPi = "a6f3ce21-0dd6", alreadyUsed = false),
        )
    }

    @Test
    fun noRepairWhenPiUnchangedOrUnknown() {
        assertFalse(ReceiverPairingRepair.shouldRepair(err, "a6f3ce21-0dd6", "A6F3CE21-0DD6", false))
        assertFalse(ReceiverPairingRepair.shouldRepair(err, "b896d7b9", null, false))
        assertFalse(ReceiverPairingRepair.shouldRepair(err, null, "a6f3ce21", false))
    }

    @Test
    fun noRepairForOtherErrorsOrSecondTime() {
        assertFalse(ReceiverPairingRepair.shouldRepair("Pairing(\"setup: PeerError(2)\")", "b896d7b9", "a6f3ce21", false))
        assertFalse(ReceiverPairingRepair.shouldRepair(err, "b896d7b9", "a6f3ce21", alreadyUsed = true))
    }

    @Test
    fun parsesPiFromTxt() {
        val txt = mapOf("pi" to "a6f3ce21-0dd6-4f78-9922-8baca6e707a1\u0000".toByteArray(), "model" to "G11".toByteArray())
        assertEquals("a6f3ce21-0dd6-4f78-9922-8baca6e707a1", ReceiverPairingRepair.piFromTxt(txt))
        assertNull(ReceiverPairingRepair.piFromTxt(mapOf("model" to "x".toByteArray())))
        assertNull(ReceiverPairingRepair.piFromTxt(mapOf("pi" to null)))
    }

    @Test
    fun onlyReceiverKeysForThisReceiverAreRemoved() {
        assertEquals(
            listOf("receiverId:BMW83593 CarPlay", "receiverPub:BMW83593 CarPlay"),
            ReceiverPairingRepair.keysToRemove("BMW83593 CarPlay"),
        )
    }
}

class ReceiverPairingRepairReviewTest {
    private val err = "Pairing(\"verify: SignatureVerifyFailed\")"

    @Test
    fun trimAndBlankHandling() {
        assertFalse(ReceiverPairingRepair.shouldRepair(err, " a6f3 ", "A6F3", false))
        assertFalse(ReceiverPairingRepair.shouldRepair(err, "", "a6f3", false))
        assertFalse(ReceiverPairingRepair.shouldRepair(err, "b896", "  ", false))
    }

    @Test
    fun piMustComeFromActiveReceiverHost() {
        ReceiverPairingRepair.notePi("a6f3", host = "172.16.224.1")
        assertEquals("a6f3", ReceiverPairingRepair.piForHost("172.16.224.1"))
        // anderes AirPlay-Gerät im selben Netz zählt nicht
        assertNull(ReceiverPairingRepair.piForHost("172.16.16.52"))
        assertNull(ReceiverPairingRepair.piForHost(null))
    }

    @Test
    fun piFromTxtEdgeCases() {
        assertNull(ReceiverPairingRepair.piFromTxt(mapOf("pi" to ByteArray(0))))
        assertNull(ReceiverPairingRepair.piFromTxt(mapOf("pi" to byteArrayOf(0, 0))))
    }
}
