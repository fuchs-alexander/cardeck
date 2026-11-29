package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

/** Echte /info-Antwort des BMW G11 NBT EVO vom 29.11. 21:40 (aus RTSP TRACE), pi = neue HU-Identität. */
class InfoPiReaderTest {
    private val body: ByteArray =
        Base64.getDecoder().decode(
            javaClass.classLoader!!
                .getResource("bmw_nbtevo_info_2026-11-29.b64")!!
                .readText()
                .trim(),
        )

    @Test
    fun readsPiFromRealBmwInfoPlist() {
        assertEquals("a6f3ce21-0dd6-4f78-9922-8baca6e707a1", InfoPiReader.topLevelString(body, "pi"))
        assertEquals("G11-NBTEvo-0716", InfoPiReader.topLevelString(body, "model"))
    }

    @Test
    fun missingKeyOrGarbageIsNull() {
        assertNull(InfoPiReader.topLevelString(body, "nope"))
        assertNull(InfoPiReader.topLevelString("not a plist".toByteArray(), "pi"))
        assertNull(InfoPiReader.topLevelString(ByteArray(0), "pi"))
    }

    @Test
    fun extractsBodyFromRtspResponse() {
        val head = "RTSP/1.0 200 OK\r\nContent-Length: ${body.size}\r\nCSeq: 0\r\n\r\n".toByteArray()
        val acc = InfoPiReader.ResponseAccumulator()
        acc.accept(head + body.copyOfRange(0, 100))
        assertNull(acc.pi())
        acc.accept(body.copyOfRange(100, body.size))
        assertEquals("a6f3ce21-0dd6-4f78-9922-8baca6e707a1", acc.pi())
    }
}
