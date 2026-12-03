package io.github.shaonialife.cardeck.audio.voicemic

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TreeMap
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Only raw, complete AAC-ELD AUs: one authenticated RTP packet per 512 samples.
 * No RTP extensions, aggregation, fragmentation, ADTS/LATM guessing or retransmission.
 * RTP sequence/PT are NOT authenticated; ordering/replay is based on the AEAD nonce.
 */
internal class VoiceMicPackets(
    key: ByteArray,
) : AutoCloseable {
    data class Au(
        val bytes: ByteArray,
        val timestamp: Long,
    )

    private val key = key.copyOf().also { require(it.size == 32) }

    private data class Pending(
        val au: Au,
        val received: Long,
    )

    private val waiting = TreeMap<Long, Pending>()
    private var next: Long? = null
    private var previous: Pair<Long, Long>? = null
    private var closed = false
    var authenticated = 0L
        private set
    var dropped = 0L
        private set
    var authErrors = 0L
        private set

    fun accept(
        packet: ByteArray,
        origin: Boolean,
        now: Long,
    ): List<Au>? {
        fun reject(): List<Au>? {
            dropped++
            return null
        }
        if (closed || !origin || packet.size !in 37..MAX_PACKET || packet[0] != 0x80.toByte()) return reject()
        val tail = packet.copyOfRange(packet.size - 8, packet.size)
        val nonce = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN).long
        if (nonce < 0 || nonce == Long.MAX_VALUE || (next != null && nonce < next!!) || waiting.containsKey(nonce)) return reject()
        val plain =
            try {
                Cipher.getInstance("ChaCha20-Poly1305").run {
                    init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(ByteArray(4) + tail))
                    updateAAD(packet.copyOfRange(4, 12))
                    doFinal(packet.copyOfRange(12, packet.size - 8))
                }
            } catch (_: java.security.GeneralSecurityException) {
                authErrors++
                return reject()
            }
        if (plain.isEmpty()) return reject()
        val timestamp = ByteBuffer.wrap(packet, 4, 4).int.toLong() and 0xffffffffL
        // These are now authenticated timestamp/SSRC bytes. Keep a single source.
        if (packet.sliceArray(8..11).any { it != 0.toByte() }) throw VoiceMicFailure(VoiceMicFailure.Code.UNSUPPORTED_SSRC)
        authenticated++
        if (next == null) next = nonce
        if (nonce - next!! > 64) throw VoiceMicFailure(VoiceMicFailure.Code.UNSUPPORTED_NONCE_WINDOW)
        waiting[nonce] = Pending(Au(plain, timestamp), now)
        if (waiting.size > 8) skipGap()
        return flush(now)
    }

    private fun skipGap() {
        val first = waiting.firstKey()
        dropped += first - next!!
        next = first
    }

    fun flush(now: Long): List<Au> {
        if (closed) return emptyList()
        val oldest = waiting.firstEntry()?.value
        if (oldest != null && !waiting.containsKey(next) && now - oldest.received >= 50) skipGap()
        val result = ArrayList<Au>()
        while (next != null) {
            val n = next!!
            val pending = waiting.remove(n) ?: break
            previous?.let { (oldNonce, oldTs) ->
                val delta = (pending.au.timestamp - oldTs) and 0xffffffffL
                if (delta != (n - oldNonce) * 512L) throw VoiceMicFailure(VoiceMicFailure.Code.UNSUPPORTED_SPF_FRAMING)
            }
            previous = n to pending.au.timestamp
            result += pending.au
            next = n + 1
        }
        return result
    }

    override fun close() {
        closed = true
        key.fill(0)
        waiting.values.forEach { it.au.bytes.fill(0) }
        waiting.clear()
    }

    companion object {
        const val MAX_PACKET = 4096

        fun inputKey(
            secret: ByteArray,
            id: Long,
        ): ByteArray {
            require(secret.isNotEmpty() && id > 0)
            val mac = Mac.getInstance("HmacSHA512")
            mac.init(SecretKeySpec("DataStream-Salt$id".toByteArray(Charsets.UTF_8), "HmacSHA512"))
            val prk = mac.doFinal(secret)
            return try {
                mac.init(SecretKeySpec(prk, "HmacSHA512"))
                mac.doFinal("DataStream-Input-Encryption-Key".toByteArray(Charsets.UTF_8) + byteArrayOf(1)).copyOf(32)
            } finally {
                prk.fill(0)
            }
        }
    }
}
