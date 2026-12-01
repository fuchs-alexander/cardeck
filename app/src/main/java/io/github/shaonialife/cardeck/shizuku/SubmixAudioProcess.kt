package io.github.shaonialife.cardeck.shizuku

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Owns the shell capture subprocess and its PCM stream. */
internal class SubmixAudioProcess private constructor(
    private val process: Process,
    private val beforeRouteRelease: () -> Unit,
    private val identityReader: (Int) -> HelperProcessIdentity?,
) : Closeable {
    var pcm: InputStream = process.inputStream
        private set

    private val closed = AtomicBoolean(false)
    private val releaseLock = Any()
    private val closeLock = Any()
    private val stderrDone = CountDownLatch(1)
    private val cleanupConfirmed = AtomicBoolean(false)
    private var helperIdentity: HelperProcessIdentity? = null
    private var cancelled = false

    private fun identify(line: String) {
        val match = Regex("CARDECK_SUBMIX_ID pid=([0-9]+) start=([0-9]+) uid=2000").matchEntire(line)
        check(match != null) { "Invalid helper identity" }
        val reported = HelperProcessIdentity(match.groupValues[1].toInt(), match.groupValues[2].toLong(), 2000)
        synchronized(releaseLock) {
            check(helperIdentity == null) { "Helper identity already published" }
            check(identityReader(reported.pid) == reported) { "Helper identity not confirmed by kernel /proc" }
            helperIdentity = reported
            if (!cancelled) {
                process.outputStream.write("START\n".toByteArray())
                process.outputStream.flush()
            }
        }
    }

    private fun acknowledgeRelease() {
        synchronized(releaseLock) {
            if (closed.get() || cancelled) return
            beforeRouteRelease()
            process.outputStream.write("RELEASE\n".toByteArray())
            process.outputStream.flush()
        }
    }

    override fun close() =
        synchronized(closeLock) {
            if (closed.get()) return
            synchronized(releaseLock) {
                // Includes startup failure and controlled pipe EOF, not only AudioSender.stop().
                beforeRouteRelease()
                cancelled = true
                // EOF is the helper's cancellation signal, including during initialization.
                runCatching { process.outputStream.close() }
            }
            runCatching {
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroy()
                    if (!process.waitFor(1, TimeUnit.SECONDS)) {
                        process.destroyForcibly()
                        process.waitFor(1, TimeUnit.SECONDS)
                    }
                }
            }.onFailure { process.destroyForcibly() }
            check(!process.isAlive) { "su client resource still alive; retaining ownership (not helper lifetime proof)" }
            val identity =
                checkNotNull(synchronized(releaseLock) { helperIdentity }) {
                    "Actual helper identity unknown (su exit is not proof); replacement remains blocked"
                }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (identityReader(identity.pid) == identity) {
                check(System.nanoTime() < deadline) { "Actual helper still alive despite su exit; replacement remains blocked" }
                Thread.sleep(20)
            }
            // A killed helper can leave a registration transaction/death cleanup in flight.
            // Require its explicit completion proof as well, never infer cleanup from a timeout.
            check(stderrDone.await(1, TimeUnit.SECONDS) && cleanupConfirmed.get()) {
                "Actual helper died without completed cleanup proof; replacement remains blocked"
            }
            runCatching { pcm.close() }
            runCatching { process.errorStream.close() }
            closed.set(true)
        }

    companion object {
        private const val ENTRY = "io.github.shaonialife.cardeck.shizuku.SubmixCaptureMain"

        fun command(
            apkPath: String,
            sampleRate: Int,
        ): List<String> {
            require(apkPath.startsWith("/") && '\u0000' !in apkPath) { "Invalid absolute APK path" }
            require(sampleRate == 44100 || sampleRate == 48000) { "Unsupported submix rate $sampleRate" }
            return listOf(
                "su",
                "2000",
                "-c",
                "CLASSPATH=${shellQuote(apkPath)} exec /system/bin/app_process /system/bin $ENTRY $sampleRate",
            )
        }

        fun start(
            apkPath: String,
            sampleRate: Int,
            log: (String) -> Unit,
            beforeRouteRelease: () -> Unit = {},
            onAcquired: (SubmixAudioProcess) -> Unit = {},
            onReady: (String) -> Unit = {},
            identityReader: (Int) -> HelperProcessIdentity? = ::readHelperProcessIdentity,
            processFactory: (List<String>) -> Process = { ProcessBuilder(it).start() },
        ): SubmixAudioProcess {
            val process = processFactory(command(apkPath, sampleRate))
            val capture = SubmixAudioProcess(process, beforeRouteRelease, identityReader)
            onAcquired(capture)
            val ready = AtomicBoolean(false)
            val readyOrExit = CountDownLatch(1)
            Thread({
                try {
                    process.errorStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            log("SUBMIX helper: ${line.take(512)}")
                            if (line.startsWith("CARDECK_SUBMIX_ID ")) capture.identify(line)
                            val identity = capture.helperIdentity
                            if (identity != null &&
                                line == "CARDECK_SUBMIX_CLEAN_EXIT pid=${identity.pid} start=${identity.startTicks}"
                            ) {
                                capture.cleanupConfirmed.set(true)
                            }
                            if (line == "CARDECK_SUBMIX_RELEASE_REQUEST") capture.acknowledgeRelease()
                            val prefix = "CARDECK_SUBMIX_READY uid=2000 rate=$sampleRate pcm=s16le channels=2"
                            if (line == prefix ||
                                line == "$prefix backend=policy-loopback" ||
                                line == "$prefix backend=legacy-submix"
                            ) {
                                synchronized(capture.releaseLock) {
                                    check(
                                        capture.helperIdentity != null && !capture.cancelled,
                                    ) { "Readiness without verified helper lifetime" }
                                }
                                onReady(if (line.endsWith("backend=policy-loopback")) "policy-loopback" else "legacy-submix")
                                log(
                                    if (line.endsWith("backend=policy-loopback")) {
                                        "AUDIO BACKEND: policy-loopback; native unity gain; MEDIA/GAME/NAVIGATION diverted, track ducking preserved, no local render"
                                    } else {
                                        "AUDIO DEGRADED: legacy-submix; PHONE VOLUME/MUTE AFFECT CAPTURE; no full-volume guarantee"
                                    },
                                )
                                ready.set(true)
                                readyOrExit.countDown()
                            }
                        }
                    }
                } catch (error: Exception) {
                    log("SUBMIX helper stderr: ${error.message}")
                } finally {
                    capture.stderrDone.countDown()
                    readyOrExit.countDown()
                }
            }, "submix-helper-stderr").apply {
                isDaemon = true
                start()
            }
            val startup =
                Executors.newSingleThreadExecutor { task ->
                    Thread(task, "submix-helper-start").apply { isDaemon = true }
                }
            val firstFrame =
                startup.submit<ByteArray> {
                    if (!readyOrExit.await(5, TimeUnit.SECONDS) || !ready.get()) {
                        throw IOException("Shell helper did not confirm UID/rate")
                    }
                    val frame = ByteArray(4)
                    var count = 0
                    while (count < frame.size) {
                        val read = process.inputStream.read(frame, count, frame.size - count)
                        if (read < 0) throw EOFException("Shell helper ended before first PCM frame")
                        count += read
                    }
                    frame
                }
            try {
                val frame = firstFrame.get(5, TimeUnit.SECONDS)
                capture.pcm = SequenceInputStream(ByteArrayInputStream(frame), process.inputStream)
                return capture
            } catch (error: Exception) {
                firstFrame.cancel(true)
                capture.close()
                throw IOException("Shell submix startup failed", error)
            } finally {
                startup.shutdownNow()
            }
        }
    }
}
