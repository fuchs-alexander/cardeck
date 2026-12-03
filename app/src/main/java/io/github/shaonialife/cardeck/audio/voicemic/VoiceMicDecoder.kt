package io.github.shaonialife.cardeck.audio.voicemic

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import java.nio.ByteBuffer

/** Single-worker-owned adapter. Never plays audio, and never tries alternate codecs/framing. */
internal class VoiceMicDecoder(
    private val pcm: (ByteArray) -> Unit,
) : AutoCloseable {
    private val codec: MediaCodec
    private var started = false
    private var outputConfirmed = false
    private var closed = false

    init {
        val format = inputFormat()
        val name =
            MediaCodecList(MediaCodecList.ALL_CODECS).findDecoderForFormat(format)
                ?: throw VoiceMicFailure(VoiceMicFailure.Code.ELD_DECODER_UNAVAILABLE)
        codec = MediaCodec.createByCodecName(name)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            started = true
        } catch (error: Exception) {
            codec.release()
            throw error
        }
    }

    fun decode(
        au: VoiceMicPackets.Au,
        ptsUs: Long,
    ) {
        check(!closed)
        if (au.bytes.isEmpty() ||
            au.bytes.size > VoiceMicPackets.MAX_PACKET
        ) {
            throw VoiceMicFailure(VoiceMicFailure.Code.UNSUPPORTED_FRAMING)
        }
        var index = codec.dequeueInputBuffer(10_000)
        if (index < 0) {
            drain()
            index = codec.dequeueInputBuffer(10_000)
        }
        if (index < 0) throw VoiceMicFailure(VoiceMicFailure.Code.DECODER_INPUT_STALLED)
        val input = checkNotNull(codec.getInputBuffer(index))
        input.clear()
        check(input.remaining() >= au.bytes.size)
        input.put(au.bytes)
        codec.queueInputBuffer(index, 0, au.bytes.size, ptsUs, 0)
        drain()
    }

    private fun drain(): Boolean {
        val info = MediaCodec.BufferInfo()
        repeat(32) {
            val index = codec.dequeueOutputBuffer(info, 0)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    validatePcm(codec.outputFormat)
                    outputConfirmed = true
                }
                index >= 0 -> {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            if (!outputConfirmed) {
                                validatePcm(codec.outputFormat)
                                outputConfirmed = true
                            }
                            check(info.size % 2 == 0)
                            val output = checkNotNull(codec.getOutputBuffer(index)).duplicate()
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            pcm(ByteArray(info.size).also { output.get(it) })
                        }
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                }
                else -> return false
            }
        }
        return false
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            if (started) {
                val slot = codec.dequeueInputBuffer(10_000)
                if (slot < 0) throw VoiceMicFailure(VoiceMicFailure.Code.EOS_INPUT_STALLED)
                codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                val deadline = System.nanoTime() + 500_000_000L
                var ended = drain()
                while (!ended && System.nanoTime() < deadline) {
                    Thread.sleep(1)
                    ended = drain()
                }
                if (!ended) throw VoiceMicFailure(VoiceMicFailure.Code.EOS_TIMEOUT)
            }
        } finally {
            try {
                if (started) codec.stop()
            } finally {
                codec.release()
            }
        }
    }

    companion object {
        fun inputFormat(): MediaFormat =
            MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 24000, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectELD)
                setInteger(MediaFormat.KEY_IS_ADTS, 0)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, VoiceMicPackets.MAX_PACKET)
                setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0xf8.toByte(), 0xec.toByte(), 0x20, 0)))
            }

        fun validatePcm(format: MediaFormat) {
            if (!format.containsKey(MediaFormat.KEY_SAMPLE_RATE) ||
                !format.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ||
                !format.containsKey(MediaFormat.KEY_PCM_ENCODING)
            ) {
                throw VoiceMicFailure(VoiceMicFailure.Code.PCM_FORMAT_NOT_CONFIRMED)
            }
            if (format.getInteger(MediaFormat.KEY_SAMPLE_RATE) != 24000 ||
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != 1 ||
                format.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
            ) {
                throw VoiceMicFailure(VoiceMicFailure.Code.PCM_FORMAT_UNSUPPORTED)
            }
        }
    }
}
