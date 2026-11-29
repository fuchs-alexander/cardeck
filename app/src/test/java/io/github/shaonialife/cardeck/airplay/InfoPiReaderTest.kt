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

class InfoPiReaderBoundsTest {
    private fun trailer(
        offsetSize: Int,
        refSize: Int,
        numObjects: Long,
        top: Long,
        tableOffset: Long,
    ): ByteArray {
        val t = ByteArray(32)
        t[6] = offsetSize.toByte()
        t[7] = refSize.toByte()

        fun put(
            at: Int,
            v: Long,
        ) {
            for (i in 0 until 8) t[at + i] = (v ushr (8 * (7 - i))).toByte()
        }
        put(8, numObjects)
        put(16, top)
        put(24, tableOffset)
        return t
    }

    @Test
    fun refSizeZeroWithHugeDictIsRejectedFast() {
        // Dict mit Längenmarker 0x7FFFFFFF, refSize 0 → früher bis 2^31 Schleifen
        val objects = byteArrayOf(0xDF.toByte(), 0x12, 0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val body = "bplist00".toByteArray() + objects
        val offsetTable = byteArrayOf(8)
        val data = body + offsetTable + trailer(1, 0, 1, 0, body.size.toLong())
        val t0 = System.nanoTime()
        org.junit.Assert.assertNull(InfoPiReader.topLevelString(data, "pi"))
        org.junit.Assert.assertTrue((System.nanoTime() - t0) < 200_000_000L)
    }

    @Test
    fun tableOffsetOutOfRangeIsNull() {
        val body = "bplist00".toByteArray() + byteArrayOf(0xD0.toByte())
        val data = body + byteArrayOf(8) + trailer(1, 1, 1, 0, 9_999)
        org.junit.Assert.assertNull(InfoPiReader.topLevelString(data, "pi"))
    }

    @Test
    fun accumulatorHandlesHeaderSplitAndPartialLen() {
        val real =
            javaClass.classLoader!!
                .getResource("bmw_nbtevo_info_2026-11-29.b64")!!
                .readText()
                .trim()
        val b =
            java.util.Base64
                .getDecoder()
                .decode(real)
        val head = "RTSP/1.0 200 OK\r\nContent-Len".toByteArray()
        val head2 = "gth: ${b.size}\r\n\r\n".toByteArray()
        val acc = InfoPiReader.ResponseAccumulator()
        acc.accept(head)
        val chunk = head2 + b + ByteArray(70_000) // nachfolgende Pairing-Bytes, > 64 KB insgesamt
        acc.accept(chunk, chunk.size)
        assertEquals("a6f3ce21-0dd6-4f78-9922-8baca6e707a1", acc.pi())
    }

    @Test
    fun noContentLengthGivesNull() {
        val acc = InfoPiReader.ResponseAccumulator()
        acc.accept("RTSP/1.0 200 OK\r\nCSeq: 0\r\n\r\nxyz".toByteArray())
        assertNull(acc.pi())
    }
}
