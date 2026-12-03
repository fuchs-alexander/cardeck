package io.github.shaonialife.cardeck.audio.voicemic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class VoiceMicPacketsTest {
    private val secret = ByteArray(32) { it.toByte() }
    private val key get() = VoiceMicPackets.inputKey(secret, 123456789)

    private fun packet(
        nonce: Long,
        timestamp: Int = (nonce * 512).toInt(),
        ssrc: Int = 0,
    ): ByteArray {
        val header =
            ByteBuffer
                .allocate(12)
                .put(0x80.toByte())
                .put(96)
                .putShort(nonce.toShort())
                .putInt(timestamp)
                .putInt(ssrc)
                .array()
        val tail =
            ByteBuffer
                .allocate(8)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(nonce)
                .array()
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(ByteArray(4) + tail))
        cipher.updateAAD(header.copyOfRange(4, 12))
        return header + cipher.doFinal(byteArrayOf(1, 2, 3)) + tail
    }

    @Test fun inputKdfMatchesIndependentVector() {
        assertEquals(
            "77cb1b1fd598d5bcf90755b9cfbfaa271cf748c5eb4ae209f509279adc211411",
            key.joinToString("") { "%02x".format(it) },
        )
    }

    @Test fun authenticatedUnsupportedSsrcHasFixedDiagnosticCode() {
        val packets = VoiceMicPackets(key)
        assertEquals(
            VoiceMicFailure.Code.UNSUPPORTED_SSRC,
            assertThrows(VoiceMicFailure::class.java) { packets.accept(packet(0, ssrc = 1), true, 0) }.code,
        )
    }

    @Test fun authenticationReplayOriginAndEnvelopeAreFailClosed() {
        val packets = VoiceMicPackets(key)
        val good = packet(0)
        assertNull(packets.accept(good, false, 0))
        assertNull(packets.accept(good.copyOf().also { it[14] = (it[14].toInt() xor 1).toByte() }, true, 0))
        assertArrayEquals(byteArrayOf(1, 2, 3), packets.accept(good, true, 0)?.single()?.bytes)
        assertNull(packets.accept(good, true, 1))
        assertNull(packets.accept(ByteArray(35), true, 1))
        assertNull(packets.accept(ByteArray(VoiceMicPackets.MAX_PACKET + 1), true, 1))
        assertNull(packets.accept(packet(1).also { it[0] = 0x90.toByte() }, true, 1))
    }

    @Test fun boundedReorderUsesAuthenticatedNonceNotSequenceAndSkipsLoss() {
        val packets = VoiceMicPackets(key)
        assertEquals(1, packets.accept(packet(0), true, 0)?.size)
        assertTrue(packets.accept(packet(2), true, 1)!!.isEmpty())
        val ordered = packets.accept(packet(1).also { it[2] = 99 }, true, 2)!!
        assertEquals(listOf(512L, 1024L), ordered.map { it.timestamp })
        assertTrue(packets.accept(packet(4), true, 3)!!.isEmpty())
        assertEquals(2048L, packets.flush(60).single().timestamp)
        assertNull(packets.accept(packet(3), true, 61))
        packets.close()
        assertNull(packets.accept(packet(5), true, 62))
    }

    @Test fun rejectsUnsupportedTimestampStrideRatherThanGuessingSpf() {
        val packets = VoiceMicPackets(key)
        packets.accept(packet(0), true, 0)
        assertEquals(
            VoiceMicFailure.Code.UNSUPPORTED_SPF_FRAMING,
            assertThrows(VoiceMicFailure::class.java) { packets.accept(packet(1, 480), true, 1) }.code,
        )
    }

    @Test fun timestampWrapIsSupportedButAuthenticatedWindowJumpIsNot() {
        val packets = VoiceMicPackets(key)
        assertEquals(0xfffffe00L, packets.accept(packet(0, -512), true, 0)!!.single().timestamp)
        assertEquals(0L, packets.accept(packet(1, 0), true, 1)!!.single().timestamp)
        assertEquals(
            VoiceMicFailure.Code.UNSUPPORTED_NONCE_WINDOW,
            assertThrows(VoiceMicFailure::class.java) { packets.accept(packet(70, 69 * 512), true, 2) }.code,
        )
    }

    @Test fun changingAuthenticatedTimestampFailsTagWithoutAdvancingReplayState() {
        val packets = VoiceMicPackets(key)
        val tampered = packet(0).also { it[4] = 1 }
        assertNull(packets.accept(tampered, true, 0))
        assertEquals(1L, packets.authErrors)
        assertEquals(1, packets.accept(packet(0), true, 1)!!.size)
    }
}
