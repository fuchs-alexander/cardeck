package io.github.shaonialife.cardeck.audio

import android.media.MediaCodec
import android.media.MediaCrypto
import android.media.MediaFormat
import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], shadows = [AacLcEncoderStopRaceTest.BlockedCodec::class])
class AacLcEncoderStopRaceTest {
    // Removing the encode/stop shared monitor must expose release while input is borrowed.
    @Test
    fun stopWaitsForBorrowedInputBuffer() = assertStopWaits(blockOutput = false)

    @Test
    fun stopWaitsForBorrowedOutputBuffer() = assertStopWaits(blockOutput = true)

    private fun assertStopWaits(blockOutput: Boolean) {
        BlockedCodec.borrowed = CountDownLatch(1)
        BlockedCodec.resume = CountDownLatch(1)
        BlockedCodec.released = AtomicBoolean(false)
        BlockedCodec.blockOutput = blockOutput
        BlockedCodec.failStart = false
        val encoder = AacLcEncoder(44100, 2, log = {})
        val field = AacLcEncoder::class.java.getDeclaredField("codec").apply { isAccessible = true }
        field.set(encoder, MediaCodec.createEncoderByType("audio/mp4a-latm"))
        val feed = Thread { encoder.encode(ByteArray(4096), 4096) }
        val stopped = CountDownLatch(1)
        val stop =
            Thread {
                encoder.stop()
                stopped.countDown()
            }
        try {
            feed.start()
            assertTrue(BlockedCodec.borrowed.await(5, TimeUnit.SECONDS))
            stop.start()
            assertFalse("codec released while capture owns input", stopped.await(200, TimeUnit.MILLISECONDS))
            assertFalse(BlockedCodec.released.get())
        } finally {
            BlockedCodec.resume.countDown()
            feed.join(5000)
            stop.join(5000)
        }
        assertFalse(feed.isAlive)
        assertFalse(stop.isAlive)
        assertTrue(BlockedCodec.released.get())
        assertTrue(encoder.encode(ByteArray(4096), 4096).isEmpty())
    }

    @Test
    fun failedCodecStartReleasesThePartiallyCreatedCodec() {
        BlockedCodec.released = AtomicBoolean(false)
        BlockedCodec.failStart = true
        val encoder = AacLcEncoder(44100, 2, log = {})
        assertFalse(encoder.start())
        assertTrue("partially created codec leaked", BlockedCodec.released.get())
        encoder.stop()
        assertFalse(encoder.started)
    }

    @Test
    fun senderStartupFailureClosesOwnedSourceAndNotifiesHostOnlyOnce() {
        BlockedCodec.released = AtomicBoolean(false)
        BlockedCodec.failStart = true
        val sourceClosed = AtomicBoolean(false)
        val source =
            object : ByteArrayInputStream(ByteArray(0)) {
                override fun close() {
                    sourceClosed.set(true)
                    super.close()
                }
            }
        var callbacks = 0
        val sender =
            AudioSender(
                host = "127.0.0.1",
                dataPort = 5000,
                streamKey = ByteArray(32),
                codec = AudioCodec.AAC_LC,
                debugSettings = null,
                log = {},
            )
        sender.onStopped = {
            assertTrue(sourceClosed.get())
            callbacks++
        }
        assertFalse(sender.start(source))
        assertFalse(sender.isRunning)
        assertTrue(sourceClosed.get())
        assertEquals(1, callbacks)
        sender.stop()
        assertEquals(1, callbacks)
    }

    @Test
    fun senderStopClosesBlockedReadAndJoinsRealWorkersBeforeCodecRelease() {
        BlockedCodec.borrowed = CountDownLatch(1)
        BlockedCodec.resume = CountDownLatch(1)
        BlockedCodec.released = AtomicBoolean(false)
        BlockedCodec.releaseDone = CountDownLatch(1)
        BlockedCodec.blockOutput = false
        BlockedCodec.failStart = false
        val reading = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val readReturned = CountDownLatch(1)
        val source =
            object : InputStream() {
                override fun read(): Int = error("frame reads only")

                override fun read(
                    buffer: ByteArray,
                    offset: Int,
                    size: Int,
                ): Int {
                    reading.countDown()
                    while (closed.count > 0) {
                        try {
                            check(closed.await(5, TimeUnit.SECONDS))
                        } catch (_: InterruptedException) {
                        }
                    }
                    readReturned.countDown()
                    return -1
                }

                override fun close() {
                    closed.countDown()
                }
            }
        val sender =
            AudioSender(
                host = "127.0.0.1",
                dataPort = 5000,
                streamKey = ByteArray(32),
                codec = AudioCodec.AAC_LC,
                debugSettings = null,
                log = {},
            )
        var callbacks = 0
        sender.onStopped = {
            assertEquals(0L, closed.count)
            callbacks++
        }
        try {
            assertTrue(sender.start(source))
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            assertTrue(BlockedCodec.borrowed.await(5, TimeUnit.SECONDS))
            sender.stop()
            assertFalse(sender.isRunning)
            assertEquals(0L, closed.count)
            assertEquals(1, callbacks)
            assertFalse("pacer still owns input", BlockedCodec.released.get())
        } finally {
            sender.stop()
            BlockedCodec.resume.countDown()
        }
        assertTrue(BlockedCodec.releaseDone.await(5, TimeUnit.SECONDS))
        assertEquals(0L, readReturned.count)
        assertTrue(BlockedCodec.released.get())
    }

    @Test
    fun senderCaptureEofStopsItselfWithoutJoiningItsOwnThread() {
        BlockedCodec.borrowed = CountDownLatch(1)
        BlockedCodec.resume = CountDownLatch(1)
        BlockedCodec.released = AtomicBoolean(false)
        BlockedCodec.releaseDone = CountDownLatch(1)
        BlockedCodec.blockOutput = false
        BlockedCodec.failStart = false
        val allowEof = CountDownLatch(1)
        val hostNotified = CountDownLatch(1)
        val source =
            object : InputStream() {
                override fun read(): Int = error("frame reads only")

                override fun read(
                    buffer: ByteArray,
                    offset: Int,
                    size: Int,
                ): Int {
                    check(allowEof.await(5, TimeUnit.SECONDS))
                    return -1
                }
            }
        val sender =
            AudioSender(
                host = "127.0.0.1",
                dataPort = 5000,
                streamKey = ByteArray(32),
                codec = AudioCodec.AAC_LC,
                debugSettings = null,
                log = {},
            )
        sender.onStopped = { hostNotified.countDown() }
        try {
            assertTrue(sender.start(source))
            assertTrue(BlockedCodec.borrowed.await(5, TimeUnit.SECONDS))
            allowEof.countDown()
            assertTrue(hostNotified.await(5, TimeUnit.SECONDS))
            assertFalse(sender.isRunning)
            assertFalse(BlockedCodec.released.get())
        } finally {
            allowEof.countDown()
            sender.stop()
            BlockedCodec.resume.countDown()
        }
        assertTrue(BlockedCodec.releaseDone.await(5, TimeUnit.SECONDS))
    }

    @Implements(MediaCodec::class)
    class BlockedCodec {
        companion object {
            lateinit var borrowed: CountDownLatch
            lateinit var resume: CountDownLatch
            lateinit var released: AtomicBoolean
            var releaseDone = CountDownLatch(0)
            var blockOutput = false
            var failStart = false
        }

        @Implementation
        protected fun dequeueInputBuffer(timeout: Long): Int = 0

        @Implementation
        protected fun getInputBuffer(index: Int): ByteBuffer {
            if (!blockOutput) block()
            check(!released.get()) { "input buffer was released" }
            return ByteBuffer.allocateDirect(4096)
        }

        private fun block() {
            borrowed.countDown()
            while (resume.count > 0) {
                try {
                    check(resume.await(5, TimeUnit.SECONDS))
                } catch (_: InterruptedException) {
                    // Model an in-flight native buffer operation, not an interruptible JVM wait.
                }
            }
        }

        @Implementation
        protected fun queueInputBuffer(
            index: Int,
            offset: Int,
            size: Int,
            time: Long,
            flags: Int,
        ) {}

        @Implementation
        protected fun dequeueOutputBuffer(
            info: MediaCodec.BufferInfo,
            timeout: Long,
        ): Int {
            if (!blockOutput) return -1
            info.set(0, 1, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
            return 0
        }

        @Implementation
        protected fun getOutputBuffer(index: Int): ByteBuffer {
            block()
            check(!released.get()) { "output buffer was released" }
            return ByteBuffer.allocateDirect(1)
        }

        @Implementation
        protected fun releaseOutputBuffer(
            index: Int,
            render: Boolean,
        ) {
            blockOutput = false
        }

        @Implementation
        protected fun configure(
            format: MediaFormat,
            surface: Surface?,
            crypto: MediaCrypto?,
            flags: Int,
        ) {}

        @Implementation
        protected fun start() {
            check(!failStart) { "injected codec start failure" }
        }

        @Implementation
        protected fun stop() {}

        @Implementation
        protected fun release() {
            released.set(true)
            releaseDone.countDown()
        }
    }
}
