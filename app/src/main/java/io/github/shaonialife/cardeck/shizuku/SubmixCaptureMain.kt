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
        val stopping = AtomicBoolean(false)
        val ready = AtomicBoolean(false)
        val cancelledAt = AtomicLong(0)
        val started = SystemClock.elapsedRealtime()

        fun release() {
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
                if ((!ready.get() && now - started > 8000) ||
                    (cancelled != 0L && now - cancelled > 1500)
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
                while (System.`in`.read() >= 0) {
                    // stdin is a lifetime pipe, not commands or PCM.
                }
            } finally {
                cancelledAt.set(SystemClock.elapsedRealtime())
                stopping.set(true)
                runCatching { release() }
            }
        }, "submix-shell-parent").apply {
            isDaemon = true
            start()
        }
        var result = 1
        try {
            val rate = submixHelperRate(Process.myUid(), args)
            System.err.println("SUBMIX helper start uid=${Process.myUid()} pid=${Process.myPid()} rate=$rate")
            if (Looper.myLooper() == null) Looper.prepareMainLooper()
            val threadClass = Class.forName("android.app.ActivityThread")
            val thread = threadClass.getMethod("systemMain").invoke(null)
            val systemContext = threadClass.getMethod("getSystemContext").invoke(thread) as Context
            val audioContext = AudioAttributionContext(systemContext)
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
            ready.set(true)
            System.err.println("CARDECK_SUBMIX_READY uid=${Process.myUid()} rate=$rate pcm=s16le channels=2")
            FileOutputStream(FileDescriptor.out).use { output ->
                val pcm = ByteArray(rate / 50 * 4)
                while (!stopping.get()) {
                    val count = record.read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)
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
            runCatching { release() }.onFailure { it.printStackTrace(System.err) }
        }
        exitProcess(result)
    }
}
