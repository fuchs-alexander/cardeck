package io.github.shaonialife.cardeck.audio.voicemic

import android.media.AudioFormat
import android.media.MediaFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Configuration/validation only: deliberately NOT a fake MediaCodec decode success. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class VoiceMicDecoderTest {
    @Test fun onlyExplicitEld512ConfigurationAndConfirmedPcm16AreAccepted() {
        val input = VoiceMicDecoder.inputFormat()
        assertEquals(24000, input.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(1, input.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        val asc = ByteArray(4)
        input.getByteBuffer("csd-0")!!.get(asc)
        assertArrayEquals(byteArrayOf(0xf8.toByte(), 0xec.toByte(), 0x20, 0), asc)
        val pcm = MediaFormat.createAudioFormat("audio/raw", 24000, 1)
        assertEquals(
            VoiceMicFailure.Code.PCM_FORMAT_NOT_CONFIRMED,
            assertThrows(VoiceMicFailure::class.java) { VoiceMicDecoder.validatePcm(pcm) }.code,
        )
        pcm.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        VoiceMicDecoder.validatePcm(pcm)
        pcm.setInteger(MediaFormat.KEY_SAMPLE_RATE, 48000)
        assertEquals(
            VoiceMicFailure.Code.PCM_FORMAT_UNSUPPORTED,
            assertThrows(VoiceMicFailure::class.java) { VoiceMicDecoder.validatePcm(pcm) }.code,
        )
    }
}
