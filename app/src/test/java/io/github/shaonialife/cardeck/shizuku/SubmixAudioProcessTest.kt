package io.github.shaonialife.cardeck.shizuku

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

class SubmixAudioProcessTest {
    @Test
    fun commandUsesRealShellUidAndQuotesApkPath() {
        assertEquals(
            listOf(
                "su",
                "2000",
                "-c",
                "CLASSPATH='/data/app/a'\\''b;\\\$x/base.apk' exec /system/bin/app_process /system/bin " +
                    "io.github.shaonialife.cardeck.shizuku.SubmixCaptureMain 44100",
            ),
            SubmixAudioProcess.command("/data/app/a'b;\\\$x/base.apk", 44100),
        )
    }

    @Test
    fun rejectsInvalidArgumentsBeforeStartingAnyProcess() {
        for ((path, rate) in listOf("relative.apk" to 44100, "/a\u0000.apk" to 44100, "/a.apk" to 16000)) {
            assertThrows(IllegalArgumentException::class.java) {
                SubmixAudioProcess.start(path, rate, {}) { error("must not start") }
            }
        }
    }

    @Test
    fun preservesFirstPcmFrameAndNeverMixesStderrIntoPcm() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0, 3, 0, 4, 0))
        val messages = mutableListOf<String>()
        val capture =
            SubmixAudioProcess.start("/a.apk", 44100, messages::add) { args ->
                assertEquals("2000", args[1])
                process
            }
        assertArrayEquals(byteArrayOf(1, 0, 2, 0, 3, 0, 4, 0), capture.pcm.readBytes())
        capture.close()
        capture.close()
        assertEquals(1, process.stdinCloses)
        assertFalse(process.isAlive)
        assertTrue(messages.any { it.contains("diagnostic only") })
    }

    @Test
    fun missingReadyOrWrongUidFailsClosedAndStopsProcess() {
        val process = FakeProcess(byteArrayOf(1, 2, 3, 4), "READY uid=0\n")
        assertThrows(IOException::class.java) {
            SubmixAudioProcess.start("/a.apk", 44100, {}) { process }
        }
        assertEquals(1, process.stdinCloses)
        assertFalse(process.isAlive)
    }

    @Test
    fun eofBeforeFirstCompleteFrameFailsAndStopsProcess() {
        val process = FakeProcess(byteArrayOf(1, 0))
        assertThrows(IOException::class.java) {
            SubmixAudioProcess.start("/a.apk", 44100, {}) { process }
        }
        assertEquals(1, process.stdinCloses)
        assertFalse(process.isAlive)
    }

    @Test
    fun startupTimeoutClosesStdinAndUnblocksReader() {
        val blocked = BlockingInput()
        val process = FakeProcess(byteArrayOf(), input = blocked)
        val start = System.nanoTime()
        assertThrows(IOException::class.java) {
            SubmixAudioProcess.start("/a.apk", 44100, {}) { process }
        }
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) < 9)
        assertTrue(blocked.closed)
        assertFalse(process.isAlive)
    }

    @Test
    fun startFailurePropagatesForExistingPlaybackFallback() {
        assertThrows(IOException::class.java) {
            SubmixAudioProcess.start("/a.apk", 44100, {}) { throw IOException("su unavailable") }
        }
    }

    @Test
    fun closeEscalatesWhenLauncherIgnoresStdinEofAndDestroy() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0), stubborn = true)
        val capture = SubmixAudioProcess.start("/a.apk", 44100, {}) { process }
        capture.close()
        assertEquals(1, process.stdinCloses)
        assertEquals(1, process.forcedDestroys)
        assertFalse(process.isAlive)
    }

    private class BlockingInput : InputStream() {
        @Volatile var closed = false

        override fun read(): Int {
            while (!closed) Thread.sleep(5)
            return -1
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeProcess(
        bytes: ByteArray,
        stderr: String = "diagnostic only\nCARDECK_SUBMIX_READY uid=2000 rate=44100 pcm=s16le channels=2\n",
        private val input: InputStream = ByteArrayInputStream(bytes),
        private val stubborn: Boolean = false,
    ) : Process() {
        var stdinCloses = 0
        var forcedDestroys = 0
        private var alive = true
        private val errors = ByteArrayInputStream(stderr.toByteArray())
        private val stdin =
            object : ByteArrayOutputStream() {
                override fun close() {
                    stdinCloses++
                    if (!stubborn) {
                        alive = false
                        input.close()
                    }
                }
            }

        override fun getOutputStream(): OutputStream = stdin

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = errors

        override fun isAlive(): Boolean = alive

        override fun waitFor(): Int {
            alive = false
            return 0
        }

        override fun waitFor(
            timeout: Long,
            unit: TimeUnit,
        ): Boolean = !alive

        override fun exitValue(): Int = if (alive) throw IllegalThreadStateException() else 0

        override fun destroy() {
            if (!stubborn) {
                alive = false
                input.close()
            }
        }

        override fun destroyForcibly(): Process {
            forcedDestroys++
            alive = false
            input.close()
            return this
        }
    }
}
