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
) : Closeable {
    var pcm: InputStream = process.inputStream
        private set

    private val closed = AtomicBoolean(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        // EOF is the helper's cancellation signal, including while AudioRecord is initializing.
        runCatching { process.outputStream.close() }
        runCatching {
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroy()
                if (!process.waitFor(1, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(1, TimeUnit.SECONDS)
                }
            }
        }.onFailure { process.destroyForcibly() }
        runCatching { pcm.close() }
        runCatching { process.errorStream.close() }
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
            processFactory: (List<String>) -> Process = { ProcessBuilder(it).start() },
        ): SubmixAudioProcess {
            val process = processFactory(command(apkPath, sampleRate))
            val capture = SubmixAudioProcess(process)
            val ready = AtomicBoolean(false)
            val readyOrExit = CountDownLatch(1)
            Thread({
                try {
                    process.errorStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            log("SUBMIX helper: ${line.take(512)}")
                            if (line == "CARDECK_SUBMIX_READY uid=2000 rate=$sampleRate pcm=s16le channels=2") {
                                ready.set(true)
                                readyOrExit.countDown()
                            }
                        }
                    }
                } catch (error: Exception) {
                    log("SUBMIX helper stderr: ${error.message}")
                } finally {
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
