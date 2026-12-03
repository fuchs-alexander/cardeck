package io.github.shaonialife.cardeck.audio.voicemic

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class VoiceMicTransactionTest {
    @Test fun explicitInputRequestAndMatchingReplyNeverClaimMedia102() {
        val tx = VoiceMicTransaction(123456789, 49173)
        val request = JSONObject(tx.request())
        assertEquals(100, request.getInt("streamType"))
        assertEquals("speechRecognition", request.getString("audioType"))
        assertEquals(0x08000000, request.getInt("audioFormat"))
        assertEquals(49173, request.getInt("dataPort"))
        assertEquals(512, request.getInt("spf"))
        assertEquals(512, request.getInt("framesPerPacket"))
        assertFalse(tx.offer(JSONObject("""{"type":"streamSetup","streamType":102,"streamConnectionID":"42"}""")))
        assertFalse(tx.offer(JSONObject("""{"type":"streamSetup","streamType":100,"streamConnectionID":"42"}""")))
        assertFalse(tx.accepted)
        assertTrue(tx.offer(JSONObject("""{"type":"streamSetup","streamType":100,"streamConnectionID":"123456789","dataPort":9999}""")))
        assertTrue(tx.accepted)
        assertFalse(tx.recorded)
        assertTrue(tx.offer(JSONObject("""{"type":"recorded"}""")))
        assertTrue(tx.recorded)
        assertEquals(49173, tx.localPort)
    }

    @Test fun lateRepliesCannotReviveCancelledTransactionAndBadSpfFailsClosed() {
        val tx = VoiceMicTransaction(123, 1234)
        tx.close()
        assertFalse(tx.offer(JSONObject("""{"type":"streamSetup","streamType":100,"streamConnectionID":"123"}""")))
        assertFalse(tx.accepted)
        val unsupported = VoiceMicTransaction(123, 1234)
        assertTrue(unsupported.offer(JSONObject("""{"type":"streamSetup","streamType":100,"streamConnectionID":"123","spf":480}""")))
        assertNotNull(unsupported.failure)
        assertFalse(unsupported.accepted)
    }
}
