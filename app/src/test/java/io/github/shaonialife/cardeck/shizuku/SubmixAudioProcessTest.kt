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
    fun pcmEofWorkerContainsCleanupFailureWithoutLosingReplacementBlock() =
        assertWorkerContainsCleanupFailure("submix-helper-pipe") {
            ByteArrayInputStream(byteArrayOf(1, 0, 2, 0)).use { pcm ->
                pcm.copyTo(ByteArrayOutputStream())
            }
        }

    @Test
    fun readerAbortWorkerContainsCleanupFailureWithoutLosingReplacementBlock() =
        assertWorkerContainsCleanupFailure("submix-helper-reader") {
            throw IOException("app reader aborted")
        }

    private fun assertWorkerContainsCleanupFailure(
        name: String,
        action: () -> Unit,
    ) {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0), reportCleanExit = false)
        val capture = startCapture("/a.apk", 44100, {}) { process }
        val uncaught =
            java.util.concurrent.atomic
                .AtomicReference<Throwable?>()
        val messages = java.util.Collections.synchronizedList(mutableListOf<String>())
        val worker = submixPipeWorker(name, { false }, messages::add, capture::close, action)
        worker.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, error -> uncaught.set(error) }
        worker.start()
        worker.join(5000)
        assertFalse("Worker must finish without escaping cleanup errors", worker.isAlive)
        assertEquals("Android's uncaught handler must not see the fail-closed error", null, uncaught.get())
        assertTrue(messages.any { it.contains("cleanup failed") && it.contains("replacement blocked") })
        // The real helper owner remains blocked after worker EOF/abort; no fake recovery/reset.
        assertThrows(IllegalStateException::class.java) { capture.close() }
    }

    @Test
    fun helperDeathDoesNotDiscardAnUnreapedSuClientResourceEither() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0), stubborn = true, immortal = true)
        val capture = startCapture("/a.apk", 44100, {}) { process }
        process.helperAlive = false
        assertThrows(IllegalStateException::class.java) { capture.close() }
        assertTrue(process.isAlive)
    }

    @Test
    fun helperDeathWithoutCompletedCleanupProofCannotAuthorizeReplacement() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0), reportCleanExit = false)
        val capture = startCapture("/a.apk", 44100, {}) { process }
        assertThrows(IllegalStateException::class.java) { capture.close() }
        assertFalse(process.isAlive)
        assertFalse(process.helperAlive)
        assertThrows(IllegalStateException::class.java) { capture.close() }
    }

    @Test
    fun unverifiedOrReusedPidCannotReceiveStartPermission() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0))
        process.kernelIdentity = HelperProcessIdentity(73, 902, 2000)
        assertThrows(IllegalStateException::class.java) {
            startCapture("/a.apk", 44100, {}) { process }
        }
        assertEquals(0, process.startRequests)
    }

    @Test
    fun deadSuClientDoesNotProveDaemonHelperEndedAndReplacementRemainsBlocked() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0), detachedHelper = true)
        val capture = startCapture("/a.apk", 44100, {}) { process }
        assertThrows(IllegalStateException::class.java) { capture.close() }
        assertFalse(process.isAlive)
        assertTrue(process.helperAlive)
        assertThrows(IllegalStateException::class.java) { capture.close() }
        process.helperAlive = false
        capture.close()
    }

    @Test
    fun missingHelperIdentityNeverAllowsFallbackEvenAfterSuExit() {
        val process = FakeProcess(byteArrayOf(), stderr = "", reportIdentity = false)
        var owned: SubmixAudioProcess? = null
        assertThrows(IllegalStateException::class.java) {
            startCapture("/a.apk", 44100, {}, onAcquired = { owned = it }) { process }
        }
        assertFalse(process.isAlive)
        assertThrows(IllegalStateException::class.java) { owned!!.close() }
    }

    @Test
    fun rearmsHostPauseGuardBeforePublishingReadyOrHandlingNextRelease() {
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val process =
            FakeProcess(
                byteArrayOf(1, 0, 2, 0),
                "CARDECK_SUBMIX_READY uid=2000 rate=44100 pcm=s16le channels=2 backend=policy-loopback\n" +
                    "CARDECK_SUBMIX_RELEASE_REQUEST\n",
                events = events,
            )
        val capture =
            startCapture(
                "/a.apk",
                44100,
                {},
                beforeRouteRelease = { events += "pause" },
                onReady = { events += "rearm" },
            ) { process }
        capture.close()
        assertEquals("rearm", events.first())
        assertTrue(events.indexOf("rearm") < events.indexOf("pause"))
    }

    @Test
    fun refusesToReportClosedWhileSubprocessStillOwnsItsRoute() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0), stubborn = true, immortal = true)
        val capture = startCapture("/a.apk", 44100, {}) { process }
        assertThrows(IllegalStateException::class.java) { capture.close() }
        assertTrue(process.isAlive)
    }

    @Test
    fun startupFailurePausesProducerBeforeCancellationRestoresRouting() {
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val process = FakeProcess(byteArrayOf(1, 0), events = events)
        assertThrows(IOException::class.java) {
            startCapture("/a.apk", 44100, {}, beforeRouteRelease = { events += "pause" }) { process }
        }
        assertEquals(listOf("pause", "stdin-close"), events.toList())
    }

    @Test
    fun unavailablePauseHookDoesNotCancelRouteAndCanBeRetried() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0))
        var fail = true
        val capture =
            startCapture("/a.apk", 44100, {}, beforeRouteRelease = {
                check(!fail) { "pause unavailable" }
            }) { process }
        assertThrows(IllegalStateException::class.java) { capture.close() }
        assertEquals(0, process.stdinCloses)
        assertTrue(process.isAlive)
        fail = false
        capture.close()
        assertFalse(process.isAlive)
    }

    @Test
    fun helperReleaseRequestPausesProducerBeforeAcknowledgementAndClose() {
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val process =
            FakeProcess(
                byteArrayOf(1, 0, 2, 0),
                "CARDECK_SUBMIX_READY uid=2000 rate=44100 pcm=s16le channels=2 backend=policy-loopback\n" +
                    "CARDECK_SUBMIX_RELEASE_REQUEST\n",
                events = events,
            )
        val acknowledged = java.util.concurrent.CountDownLatch(1)
        val capture =
            startCapture("/a.apk", 44100, {}, beforeRouteRelease = {
                events += "pause"
                acknowledged.countDown()
            }) { process }
        assertTrue(acknowledged.await(2, TimeUnit.SECONDS))
        capture.close()
        assertTrue(events.indexOf("pause") < events.indexOf("ack"))
        assertTrue(events.indexOf("pause") < events.indexOf("stdin-close"))
    }

    @Test
    fun acceptsPolicyLoopbackOnlyAfterExplicitBackendReadiness() {
        val process =
            FakeProcess(
                byteArrayOf(1, 0, 2, 0),
                "CARDECK_SUBMIX_READY uid=2000 rate=44100 pcm=s16le channels=2 backend=policy-loopback\n",
            )
        val messages = mutableListOf<String>()
        val backends = mutableListOf<String>()
        val capture = startCapture("/a.apk", 44100, messages::add, onReady = backends::add) { process }
        assertEquals(1, process.startRequests)
        assertArrayEquals(byteArrayOf(1, 0, 2, 0), capture.pcm.readBytes())
        assertTrue(messages.any { it.contains("policy-loopback") })
        assertEquals(listOf("policy-loopback"), backends)
        capture.close()
    }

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
                startCapture(path, rate, {}) { error("must not start") }
            }
        }
    }

    @Test
    fun preservesFirstPcmFrameAndNeverMixesStderrIntoPcm() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0, 3, 0, 4, 0))
        val messages = mutableListOf<String>()
        val capture =
            startCapture("/a.apk", 44100, messages::add) { args ->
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
            startCapture("/a.apk", 44100, {}) { process }
        }
        assertEquals(1, process.stdinCloses)
        assertFalse(process.isAlive)
    }

    @Test
    fun eofBeforeFirstCompleteFrameFailsAndStopsProcess() {
        val process = FakeProcess(byteArrayOf(1, 0))
        assertThrows(IOException::class.java) {
            startCapture("/a.apk", 44100, {}) { process }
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
            startCapture("/a.apk", 44100, {}) { process }
        }
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) < 9)
        assertTrue(blocked.closed)
        assertFalse(process.isAlive)
    }

    @Test
    fun startFailurePropagatesForExistingPlaybackFallback() {
        assertThrows(IOException::class.java) {
            startCapture("/a.apk", 44100, {}) { throw IOException("su unavailable") }
        }
    }

    @Test
    fun closeEscalatesWhenLauncherIgnoresStdinEofAndDestroy() {
        val process = FakeProcess(byteArrayOf(1, 0, 2, 0), stubborn = true)
        val capture = startCapture("/a.apk", 44100, {}) { process }
        capture.close()
        assertEquals(1, process.stdinCloses)
        assertEquals(1, process.forcedDestroys)
        assertFalse(process.isAlive)
    }

    private fun startCapture(
        apk: String,
        rate: Int,
        log: (String) -> Unit,
        beforeRouteRelease: () -> Unit = {},
        onAcquired: (SubmixAudioProcess) -> Unit = {},
        onReady: (String) -> Unit = {},
        processFactory: (List<String>) -> Process,
    ): SubmixAudioProcess {
        var launcher: FakeProcess? = null
        return SubmixAudioProcess.start(
            apk,
            rate,
            log,
            beforeRouteRelease,
            onAcquired,
            onReady,
            identityReader = { launcher?.takeIf { it.helperAlive }?.kernelIdentity },
            processFactory = { args -> processFactory(args).also { launcher = it as FakeProcess } },
        )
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
        private val events: MutableList<String> = mutableListOf(),
        private val immortal: Boolean = false,
        private val detachedHelper: Boolean = false,
        reportIdentity: Boolean = true,
        reportCleanExit: Boolean = true,
    ) : Process() {
        var stdinCloses = 0
        var forcedDestroys = 0
        var startRequests = 0
        private var alive = true
        val identity = HelperProcessIdentity(73, 901, 2000)
        var kernelIdentity = identity

        @Volatile var helperAlive = true
        private val errors =
            ByteArrayInputStream(
                (
                    (if (reportIdentity) "CARDECK_SUBMIX_ID pid=73 start=901 uid=2000\n" else "") + stderr +
                        (if (reportCleanExit) "CARDECK_SUBMIX_CLEAN_EXIT pid=73 start=901\n" else "")
                ).toByteArray(),
            )
        private val stdin =
            object : ByteArrayOutputStream() {
                override fun write(
                    bytes: ByteArray,
                    off: Int,
                    len: Int,
                ) {
                    if (bytes.copyOfRange(off, off + len).decodeToString() == "RELEASE\n") events += "ack"
                    if (bytes.copyOfRange(off, off + len).decodeToString() == "START\n") startRequests++
                    super.write(bytes, off, len)
                }

                override fun close() {
                    events += "stdin-close"
                    stdinCloses++
                    if (!stubborn) {
                        alive = false
                        if (!detachedHelper) helperAlive = false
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
            if (!immortal) {
                alive = false
                if (!detachedHelper) helperAlive = false
                input.close()
            }
            return this
        }
    }
}
