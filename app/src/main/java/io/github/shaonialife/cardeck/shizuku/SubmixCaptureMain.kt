package io.github.shaonialife.cardeck.shizuku

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.annotation.Keep
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess

/** app_process entry point. stdout is exclusively PCM16LE stereo; diagnostics use stderr. */
@Keep
object SubmixCaptureMain {
    @JvmStatic
    @SuppressLint("MissingPermission", "WrongConstant")
    fun main(args: Array<String>) {
        val recorder = AtomicReference<AudioRecord?>()
        var loopback: PolicyLoopbackCapture? = null
        val stopping = AtomicBoolean(false)
        val parentGone = AtomicBoolean(false)
        val startGate = HelperStartGate()
        val releaseAcknowledged = Semaphore(0)
        val releaseRequested = AtomicBoolean(false)
        val ready = AtomicBoolean(false)
        val cancelledAt = AtomicLong(0)
        val started = SystemClock.elapsedRealtime()

        fun pauseProducer() {
            if (parentGone.get()) return // Host is gone: Binder policy-death cleanup is the last resort.
            releaseRequested.set(true)
            System.err.println("CARDECK_SUBMIX_RELEASE_REQUEST")
            while (!parentGone.get()) {
                if (releaseAcknowledged.tryAcquire(100, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    releaseRequested.set(false)
                    return
                }
            }
        }

        fun release() {
            loopback?.let {
                it.close()
                loopback = null
            }
            if (recorder.get() != null) pauseProducer()
            recorder.getAndSet(null)?.let { record ->
                try {
                    runCatching { record.stop() }
                } finally {
                    record.release()
                    System.err.println("SUBMIX helper RELEASED")
                }
            }
        }
        // A separate watchdog also bounds stuck initialization/release after parent death.
        Thread({
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val cancelled = cancelledAt.get()
                if ((!ready.get() && !releaseRequested.get() && now - started > 8000) ||
                    (parentGone.get() && cancelled != 0L && now - cancelled > 1500)
                ) {
                    System.err.println("SUBMIX helper watchdog: init/cancel deadline exceeded")
                    Runtime.getRuntime().halt(124)
                }
                Thread.sleep(100)
            }
        }, "submix-shell-watchdog").apply {
            isDaemon = true
            start()
        }
        Thread({
            try {
                System.`in`.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line == "RELEASE") releaseAcknowledged.release()
                        if (line == "START") startGate.permit()
                    }
                }
            } finally {
                cancelledAt.set(SystemClock.elapsedRealtime())
                parentGone.set(true)
                stopping.set(true)
                startGate.cancel()
                // Only the capture thread owns release: never free a buffer during read/start.
            }
        }, "submix-shell-parent").apply {
            isDaemon = true
            start()
        }
        var result = 1
        var ownIdentity: HelperProcessIdentity? = null
        try {
            val rate = submixHelperRate(Process.myUid(), args)
            val identity = checkNotNull(readHelperProcessIdentity(Process.myPid()))
            ownIdentity = identity
            System.err.println("CARDECK_SUBMIX_ID pid=${identity.pid} start=${identity.startTicks} uid=${identity.uid}")
            startGate.awaitPermission() // No framework init/registration before host verifies actual helper.
            System.err.println("SUBMIX helper start uid=${Process.myUid()} pid=${Process.myPid()} rate=$rate")
            if (Looper.myLooper() == null) Looper.prepareMainLooper()
            val threadClass = Class.forName("android.app.ActivityThread")
            val thread = threadClass.getMethod("systemMain").invoke(null)
            val systemContext = threadClass.getMethod("getSystemContext").invoke(thread) as Context
            val audioContext = AudioAttributionContext(systemContext)
            var backend = "legacy-submix"
            if (rate == 44100) {
                val candidate = PolicyLoopbackCapture(AndroidPolicyLoopback(audioContext), ::pauseProducer)
                loopback = candidate
                try {
                    startGate.ensureActive()
                    candidate.start(rate)
                    backend = "policy-loopback"
                    System.err.println(
                        "AUDIO BACKEND: policy-loopback; native unity gain; MEDIA/GAME/NAVIGATION LOOP_BACK only; track ducking preserved",
                    )
                } catch (error: Throwable) {
                    // Never overlap routes or silently discard unknown cleanup ownership.
                    check(candidate.closed) { "Policy cleanup incomplete; refusing legacy overlap: $error" }
                    loopback = null
                    check(!stopping.get()) { "Parent closed during policy initialization" }
                    System.err.println("AUDIO DEGRADED: policy-loopback failed: $error; legacy-submix is PHONE-VOLUME DEPENDENT")
                }
            } else {
                System.err.println("AUDIO DEGRADED: policy-loopback supports 44100 only; legacy-submix is PHONE-VOLUME DEPENDENT")
            }
            if (loopback == null) {
                startGate.ensureActive()
                val format =
                    AudioFormat
                        .Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .setSampleRate(rate)
                        .build()
                val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                check(minimum > 0) { "Submix minBuffer=$minimum" }
                val builder =
                    AudioRecord
                        .Builder()
                        .setAudioSource(8) // REMOTE_SUBMIX only; never a microphone.
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(maxOf(minimum * 4, 16384))
                AudioRecord.Builder::class.java
                    .getMethod("setContext", Context::class.java)
                    .invoke(builder, audioContext)
                val record = builder.build()
                recorder.set(record)
                check(!stopping.get()) { "Parent closed during initialization" }
                check(record.state == AudioRecord.STATE_INITIALIZED) { "Submix not initialized" }
                check(record.sampleRate == rate) { "Unexpected sample rate ${record.sampleRate}" }
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Submix not recording" }
            }
            check(!stopping.get()) { "Parent closed during initialization" }
            ready.set(true)
            System.err.println("CARDECK_SUBMIX_READY uid=${Process.myUid()} rate=$rate pcm=s16le channels=2 backend=$backend")
            FileOutputStream(FileDescriptor.out).use { output ->
                val pcm = ByteArray(rate / 50 * 4)
                while (!stopping.get()) {
                    val count = loopback?.read(pcm) ?: checkNotNull(recorder.get()).read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)
                    check(count >= 0) { "Submix read=$count" }
                    if (count == 0) {
                        Thread.sleep(5)
                    } else {
                        output.write(pcm, 0, count)
                    }
                }
            }
            result = 0
        } catch (error: Throwable) {
            if (!stopping.get()) error.printStackTrace(System.err)
        } finally {
            cancelledAt.compareAndSet(0, SystemClock.elapsedRealtime())
            runCatching { release() }
                .onSuccess {
                    ownIdentity?.let { identity ->
                        System.err.println("CARDECK_SUBMIX_CLEAN_EXIT pid=${identity.pid} start=${identity.startTicks}")
                    }
                }.onFailure { it.printStackTrace(System.err) }
        }
        exitProcess(result)
    }
}
