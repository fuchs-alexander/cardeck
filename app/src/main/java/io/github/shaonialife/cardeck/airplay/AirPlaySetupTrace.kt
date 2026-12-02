package io.github.shaonialife.cardeck.airplay

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Debug observer; with onMessage, continuously deliver messages without raw logging. Feed in wire order. */
internal class AirPlaySetupTrace(
    private val label: String,
    private val encrypted: Boolean,
    private val open: (nonce: ByteArray, aad: ByteArray, sealed: ByteArray) -> ByteArray?,
    private val log: (String) -> Unit,
    private val onMessage: ((List<String>, ByteArray) -> Unit)? = null,
) {
    private var stopped = false
    val finished: Boolean get() = stopped

    private val lengthBytes = ByteArray(2)
    private var lengthSize = 0
    private var frame: ByteArray? = null
    private var frameSize = 0
    private var counter = 0L

    private var headerBytes: ByteArrayOutputStream? = ByteArrayOutputStream()
    private var headerTail = 0
    private var headers = emptyList<String>()
    private var body: ByteArray? = null
    private var bodySize = 0

    fun accept(
        bytes: ByteArray,
        size: Int = bytes.size,
    ) {
        if (finished || size == 0) return
        runCatching {
            require(size in 1..bytes.size)
            if (encrypted) acceptEncrypted(bytes, size) else acceptPlain(bytes, size)
        }.onFailure {
            if (!finished) {
                stop()
                // Callback exceptions may contain sensitive data; report no exception details.
                runCatching { log("AIRPLAY: RTSP TRACE $label stopped before a complete message") }
            }
        }
    }

    private fun acceptEncrypted(
        bytes: ByteArray,
        size: Int,
    ) {
        var offset = 0
        while (offset < size && !finished) {
            val sealed =
                frame ?: run {
                    val count = minOf(lengthBytes.size - lengthSize, size - offset)
                    bytes.copyInto(lengthBytes, lengthSize, offset, offset + count)
                    offset += count
                    lengthSize += count
                    if (lengthSize < lengthBytes.size) return

                    val length = (lengthBytes[0].toInt() and 0xff) or ((lengthBytes[1].toInt() and 0xff) shl 8)
                    require(length > 0)
                    ByteArray(length + TAG_BYTES).also { frame = it }
                }
            val count = minOf(sealed.size - frameSize, size - offset)
            bytes.copyInto(sealed, frameSize, offset, offset + count)
            offset += count
            frameSize += count
            if (frameSize < sealed.size) return

            val nonce =
                ByteBuffer
                    .allocate(12)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putLong(4, counter++)
                    .array()
            val plaintext = open(nonce, lengthBytes.copyOf(), sealed)
            require(plaintext != null && plaintext.size == sealed.size - TAG_BYTES)
            frame = null
            frameSize = 0
            lengthSize = 0
            acceptPlain(plaintext, plaintext.size)
        }
    }

    private fun acceptPlain(
        bytes: ByteArray,
        size: Int,
    ) {
        var offset = 0
        while (offset < size && !finished) {
            headerBytes?.let { header ->
                while (offset < size) {
                    require(header.size() < MAX_HEADER_BYTES)
                    val byte = bytes[offset++].toInt() and 0xff
                    header.write(byte)
                    headerTail = (headerTail shl 8) or byte
                    if (headerTail == HEADER_END) {
                        val raw = header.toByteArray()
                        headers = String(raw, 0, raw.size - 4, Charsets.ISO_8859_1).split("\r\n")
                        body = ByteArray(contentLength())
                        headerBytes = null
                        break
                    }
                }
            }
            val payload = body ?: return
            val count = minOf(payload.size - bodySize, size - offset)
            bytes.copyInto(payload, bodySize, offset, offset + count)
            offset += count
            bodySize += count
            if (bodySize == payload.size) {
                val messageHeaders = headers
                if (onMessage == null) {
                    stop()
                    logMessage(messageHeaders, payload)
                } else {
                    headerBytes = ByteArrayOutputStream()
                    headerTail = 0
                    headers = emptyList()
                    body = null
                    bodySize = 0
                    onMessage.invoke(messageHeaders, payload)
                }
            }
        }
    }

    private fun contentLength(): Int {
        val startLine = headers.first()
        require(
            startLine.startsWith("RTSP/") ||
                startLine.contains(" RTSP/") ||
                startLine.startsWith("HTTP/") ||
                startLine.contains(" HTTP/"),
        )
        var length: Int? = null
        for (index in 1 until headers.size) {
            val line = headers[index]
            val colon = line.indexOf(':')
            if (colon < 0 || !line.substring(0, colon).trim().equals("Content-Length", ignoreCase = true)) continue
            val value = line.substring(colon + 1).trim()
            val parsed = value.toIntOrNull()
            require(value.all { it in '0'..'9' } && parsed != null && parsed in 0..MAX_BODY_BYTES)
            require(length == null || length == parsed)
            length = parsed
        }
        return length ?: 0
    }

    private fun logMessage(
        messageHeaders: List<String>,
        payload: ByteArray,
    ) {
        val prefix = "AIRPLAY: RTSP TRACE $label"
        for (line in messageHeaders) log("$prefix header $line")

        val base64 = Base64.getEncoder().encodeToString(payload)
        val chunks = if (base64.isEmpty()) listOf("") else base64.chunked(LOG_CHUNK_SIZE)
        chunks.forEachIndexed { index, chunk ->
            log("$prefix bodyBase64 ${index + 1}/${chunks.size}=$chunk")
        }
    }

    private fun stop() {
        stopped = true
        frame = null
        headerBytes = null
        headers = emptyList()
        body = null
    }

    private companion object {
        const val TAG_BYTES = 16
        const val MAX_HEADER_BYTES = 16 * 1024
        const val MAX_BODY_BYTES = 64 * 1024
        const val HEADER_END = 0x0d0a0d0a
        const val LOG_CHUNK_SIZE = 1600
    }
}
