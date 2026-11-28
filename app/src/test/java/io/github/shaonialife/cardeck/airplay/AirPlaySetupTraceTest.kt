package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class AirPlaySetupTraceTest {
    private val logs = mutableListOf<String>()

    @Test
    fun clearResponseUsesOnlyTheFirstMessageAndTheValidReadBytes() {
        val headers = "RTSP/1.0 200 OK\r\nCSeq: 1\r\ncOnTeNt-LeNgTh: 7\r\n\r\n"
        val body = byteArrayOf(0, 13, 10, 13, 10, -1, 42)
        val message = headers.toByteArray() + body
        val trace = clearTrace()

        trace.accept(message.copyOfRange(0, message.size - 1) + message.last(), message.size - 1)
        assertFalse(trace.finished)
        assertTrue(logs.isEmpty())
        val lastRead = byteArrayOf(message.last()) + "RTSP/1.0 500 ERROR\r\n\r\n".toByteArray()
        val original = lastRead.copyOf()
        trace.accept(lastRead)
        trace.accept(message)

        assertArrayEquals(original, lastRead)
        assertTrue(trace.finished)
        assertEquals(headers, loggedHeaders())
        assertArrayEquals(body, loggedBody())
    }

    @Test
    fun encryptedRequestReassemblesFramesAcrossSingleByteReads() {
        val body = ByteArray(300) { it.toByte() }
        val headers = "SETUP /setup RTSP/1.0\r\nContent-Length: ${body.size}\r\n\r\n"
        val plaintext = headers.toByteArray() + body
        val frames =
            seal(0, plaintext.copyOfRange(0, 29)) +
                seal(1, plaintext.copyOfRange(29, plaintext.size)) +
                seal(2, "GET /info RTSP/1.0\r\n\r\n".toByteArray())
        val trace =
            AirPlaySetupTrace(
                label = "tx",
                encrypted = true,
                open = { nonce, aad, sealed -> cipher(Cipher.DECRYPT_MODE, nonce, aad).doFinal(sealed) },
                log = { logs += it },
            )

        frames.forEach { trace.accept(byteArrayOf(it)) }

        assertTrue(trace.finished)
        assertEquals(headers, loggedHeaders())
        assertArrayEquals(body, loggedBody())
    }

    @Test
    fun clearResponseWithoutContentLengthCompletesAtEndOfHeaders() {
        val headers = "RTSP/1.0 403 Forbidden\r\nCSeq: 9\r\n\r\n"
        val trace = clearTrace()

        trace.accept((headers + "RTSP/1.0 200 OK\r\nContent-Length: 1\r\n\r\nX").toByteArray())

        assertTrue(trace.finished)
        assertEquals(headers, loggedHeaders())
        assertArrayEquals(byteArrayOf(), loggedBody())
    }

    @Test
    fun acceptsAFull64KiBBody() {
        val body = ByteArray(64 * 1024) { it.toByte() }
        val trace = clearTrace()

        trace.accept("RTSP/1.0 200 OK\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body)

        assertTrue(trace.finished)
        val chunks = logs.filter { " bodyBase64 " in it }
        assertTrue(chunks.size > 1)
        chunks.forEachIndexed { index, line ->
            assertTrue(line.contains(" bodyBase64 ${index + 1}/${chunks.size}="))
            assertTrue(line.substringAfter('=').length <= 1600)
        }
        assertArrayEquals(body, loggedBody())
    }

    @Test
    fun rejectsUnboundedInputWithoutLoggingAPartialMessage() {
        val oversizedBodyTrace = clearTrace()
        oversizedBodyTrace.accept("RTSP/1.0 200 OK\r\nContent-Length: 2147483647\r\n\r\n".toByteArray())

        val oversizedHeaderTrace = clearTrace()
        oversizedHeaderTrace.accept(ByteArray(256 * 1024) { 'x'.code.toByte() })

        assertTrue(oversizedBodyTrace.finished)
        assertTrue(oversizedHeaderTrace.finished)
        assertFalse(logs.any { " header " in it || " bodyBase64 " in it })
    }

    @Test
    fun failureToOpenStopsTheTraceWithoutLeakingExceptionText() {
        var attempts = 0
        val trace =
            AirPlaySetupTrace(
                label = "rx",
                encrypted = true,
                open = { _, _, _ ->
                    attempts++
                    error("secret from callback")
                },
                log = { logs += it },
            )
        val data = seal(0, "RTSP/1.0 200 OK\r\n\r\n".toByteArray())

        trace.accept(data)
        trace.accept(data)

        assertTrue(trace.finished)
        assertEquals(1, attempts)
        assertFalse(logs.any { "secret" in it || " header " in it || " bodyBase64 " in it })
    }

    @Test
    fun throwingLoggerDoesNotEscapeAccept() {
        val trace = AirPlaySetupTrace("rx", false, { _, _, _ -> null }, { error("unavailable") })

        trace.accept("RTSP/1.0 200 OK\r\n\r\n".toByteArray())

        assertTrue(trace.finished)
    }

    private fun clearTrace(): AirPlaySetupTrace = AirPlaySetupTrace("rx", false, { _, _, _ -> null }, { logs += it })

    private fun loggedHeaders(): String =
        logs
            .filter { " header " in it }
            .joinToString("\r\n", postfix = "\r\n\r\n") { it.substringAfter(" header ") }

    private fun loggedBody(): ByteArray =
        Base64.getDecoder().decode(
            logs
                .filter { " bodyBase64 " in it }
                .joinToString("") { it.substringAfter('=', "") },
        )

    private fun seal(
        counter: Long,
        plaintext: ByteArray,
    ): ByteArray {
        val nonce =
            ByteBuffer
                .allocate(12)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(4, counter)
                .array()
        val aad =
            ByteBuffer
                .allocate(2)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putShort(plaintext.size.toShort())
                .array()
        return aad + cipher(Cipher.ENCRYPT_MODE, nonce, aad).doFinal(plaintext)
    }

    private fun cipher(
        mode: Int,
        nonce: ByteArray,
        aad: ByteArray,
    ): Cipher =
        Cipher.getInstance("ChaCha20-Poly1305").apply {
            init(mode, SecretKeySpec(ByteArray(32) { it.toByte() }, "ChaCha20"), IvParameterSpec(nonce))
            updateAAD(aad)
        }
}
