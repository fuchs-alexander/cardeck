package io.github.shaonialife.cardeck.audio.voicemic

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

internal class VoiceMicWav private constructor(
    val file: File,
    private val output: RandomAccessFile,
    private val maxPcmBytes: Int,
) : AutoCloseable {
    var pcmBytes = 0
        private set
    private var closed = false

    fun write(pcm: ByteArray) {
        check(!closed)
        require(pcm.size % 2 == 0) { "PCM16 alignment" }
        if (pcm.size > maxPcmBytes - pcmBytes) throw LimitReached()
        try {
            output.write(pcm)
            pcmBytes += pcm.size
        } catch (error: IOException) {
            // Count only complete samples successfully persisted before an I/O failure.
            pcmBytes = ((output.length() - 44).coerceAtLeast(0).toInt() / 2) * 2
            throw error
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            output.setLength(44L + pcmBytes)
            output.seek(0)
            output.write(header(pcmBytes))
            output.fd.sync()
        } finally {
            try {
                output.close()
            } finally {
                releaseReservation(file)
            }
        }
    }

    companion object {
        private val reservations = HashMap<String, Long>()

        @Synchronized private fun releaseReservation(file: File) {
            reservations.remove(file.canonicalPath)
        }

        @Synchronized fun create(
            directory: File,
            name: String,
            maxPcmBytes: Int = 3 * 1024 * 1024,
            budgetBytes: Long = 30L * 1024 * 1024,
        ): VoiceMicWav {
            require(name.matches(Regex("[A-Za-z0-9_-]+")) && maxPcmBytes > 0 && maxPcmBytes % 2 == 0)
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("private WAV directory unavailable")
            val existing = directory.listFiles() ?: throw IOException("cannot inspect WAV budget")
            // Reserve a whole file's maximum, so a running probe cannot overrun the directory budget.
            val committed = existing.sumOf { maxOf(it.length(), reservations[it.canonicalPath] ?: 0L) }
            if (committed + maxPcmBytes + 44 > budgetBytes) throw IOException("private WAV budget full")
            val file = File(directory, "$name.wav")
            Files.createFile(file.toPath()) // CREATE_NEW, never overwrite/truncate existing evidence.
            val output = RandomAccessFile(file, "rw")
            return try {
                output.write(header(0))
                reservations[file.canonicalPath] = maxPcmBytes.toLong() + 44
                VoiceMicWav(file, output, maxPcmBytes)
            } catch (error: Exception) {
                output.close()
                throw error
            }
        }

        private fun header(size: Int): ByteArray =
            ByteBuffer
                .allocate(44)
                .order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray(Charsets.US_ASCII))
                .putInt(36 + size)
                .put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
                .putInt(16)
                .putShort(1)
                .putShort(1)
                .putInt(24000)
                .putInt(48000)
                .putShort(2)
                .putShort(16)
                .put("data".toByteArray(Charsets.US_ASCII))
                .putInt(size)
                .array()
    }

    class LimitReached : IOException("WAV PCM limit")
}
