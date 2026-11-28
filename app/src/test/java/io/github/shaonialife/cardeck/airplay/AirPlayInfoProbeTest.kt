package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AirPlayInfoProbeTest {
    @Test
    fun variantIsReadFromProperty() {
        assertNull(AirPlayInfoProbe.variant(null))
        assertNull(AirPlayInfoProbe.variant("0"))
        assertEquals(AirPlayInfoProbe.Variant.NO_BODY, AirPlayInfoProbe.variant("1"))
        assertEquals(AirPlayInfoProbe.Variant.NO_BODY, AirPlayInfoProbe.variant("nobody"))
        assertEquals(AirPlayInfoProbe.Variant.EMPTY_PLIST, AirPlayInfoProbe.variant("empty"))
    }

    @Test
    fun requestWithoutBodyHasNoContentHeaders() {
        val text = String(AirPlayInfoProbe.request(AirPlayInfoProbe.Variant.NO_BODY), Charsets.US_ASCII)
        assertEquals("GET /info RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: AirPlay/960.13.1\r\n\r\n", text)
    }

    @Test
    fun requestWithEmptyPlistCarriesFortyTwoByteDictionary() {
        val bytes = AirPlayInfoProbe.request(AirPlayInfoProbe.Variant.EMPTY_PLIST)
        val text = String(bytes, Charsets.ISO_8859_1)
        val split = text.indexOf("\r\n\r\n") + 4
        assert(text.startsWith("GET /info RTSP/1.0\r\nCSeq: 1\r\n"))
        assert(text.contains("Content-Type: application/x-apple-binary-plist\r\n"))
        assert(text.contains("Content-Length: 42\r\n"))
        val body = bytes.copyOfRange(split, bytes.size)
        assertEquals(42, body.size)
        assertArrayEquals("bplist00".toByteArray(), body.copyOfRange(0, 8))
        // Reference: python3 plistlib.dumps({}, fmt=FMT_BINARY)
        val reference =
            "62706c6973743030d0080000000000000101000000000000000100000000000000000000000000000009"
                .chunked(2)
                .map { it.toInt(16).toByte() }
                .toByteArray()
        assertArrayEquals(reference, body)
    }
}
