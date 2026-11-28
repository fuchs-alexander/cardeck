package io.github.shaonialife.cardeck.airplay

import java.net.InetSocketAddress
import java.net.Socket

/**
 * Debug-only: asks the receiver for `/info` on a second plain connection, without
 * the `txtAirPlay` qualifier the native session sends. Used to check whether an
 * older head unit (BMW NBT EVO, AirTunes 280) only reports `displays` for an
 * unqualified request. Never part of the regular session flow.
 */
internal object AirPlayInfoProbe {
    enum class Variant { NO_BODY, EMPTY_PLIST }

    fun variant(property: String?): Variant? =
        when (property?.trim()?.lowercase()) {
            "1", "nobody" -> Variant.NO_BODY
            "empty" -> Variant.EMPTY_PLIST
            else -> null
        }

    /** Empty binary plist dictionary (`{}`), 42 bytes. */
    private val EMPTY_DICT: ByteArray =
        "bplist00".toByteArray() + byteArrayOf(0xD0.toByte(), 0x08) +
            ByteArray(6) + byteArrayOf(1, 1) + longBytes(1) + longBytes(0) + longBytes(9)

    private fun longBytes(value: Long): ByteArray = ByteArray(8) { i -> (value ushr (8 * (7 - i))).toByte() }

    fun request(variant: Variant): ByteArray {
        val head = StringBuilder("GET /info RTSP/1.0\r\nCSeq: 1\r\n")
        return when (variant) {
            Variant.NO_BODY -> {
                head.append("User-Agent: AirPlay/960.13.1\r\n\r\n")
                head.toString().toByteArray(Charsets.US_ASCII)
            }
            Variant.EMPTY_PLIST -> {
                head.append("User-Agent: AirPlay/960.13.1\r\n")
                head.append("Content-Type: application/x-apple-binary-plist\r\n")
                head.append("Content-Length: ${EMPTY_DICT.size}\r\n\r\n")
                head.toString().toByteArray(Charsets.US_ASCII) + EMPTY_DICT
            }
        }
    }

    /** Runs the probe on its own thread; errors are logged, never thrown. */
    fun runAsync(
        host: String,
        port: Int,
        variant: Variant,
        log: (String) -> Unit,
    ) {
        Thread({
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 3_000)
                    socket.soTimeout = 3_000
                    log("AIRPLAY: /info probe ($variant) → $host:$port")
                    socket.getOutputStream().apply {
                        write(request(variant))
                        flush()
                    }
                    val trace = AirPlaySetupTrace("/info probe $variant response", false, { _, _, _ -> null }, log)
                    val buf = ByteArray(16 * 1024)
                    val input = socket.getInputStream()
                    while (!trace.finished) {
                        val n = input.read(buf)
                        if (n < 0) break
                        trace.accept(buf, n)
                    }
                }
            }.onFailure { log("AIRPLAY: /info probe ($variant) failed: ${it.javaClass.simpleName} ${it.message}") }
        }, "airplay-info-probe").apply {
            isDaemon = true
            start()
        }
    }
}
