package io.github.shaonialife.cardeck.audio.voicemic

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal class VoiceMicWorker(
    private val open: () -> Resources,
    private val setup: (Int, () -> Unit) -> Boolean,
    private val fallback: () -> Unit,
    private val log: (String) -> Unit,
    private val ended: () -> Unit = {},
) : AutoCloseable {
    interface Resources : AutoCloseable {
        val port: Int

        fun run(running: () -> Boolean)

        fun unblock()
    }

    private val lock = Any()
    private val started = AtomicBoolean(false)
    private val done = CountDownLatch(1)
    private var stopped = false
    private var resources: Resources? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return
        Thread({
            var own: Resources? = null
            var attempted = false
            var phase = VoiceMicFailure.Phase.OPEN
            try {
                if (!running()) return@Thread
                own = open()
                synchronized(lock) {
                    if (stopped) own.unblock() else resources = own
                }
                phase = VoiceMicFailure.Phase.SETUP
                if (running() && setup(own.port) { attempted = true }) {
                    if (running()) {
                        phase = VoiceMicFailure.Phase.RECEIVE_DECODE
                        own.run(::running)
                    }
                }
            } catch (error: Exception) {
                // Never log provider/codec/network exception messages (may include payloads).
                log("HUMIC: stopped ${VoiceMicFailure.diagnostic(error, phase)}")
            } finally {
                close()
                try {
                    // This is the worker itself: no codec/WAV/key release before work returns.
                    own?.close()
                } catch (error: Exception) {
                    log("HUMIC: finalize-failed ${VoiceMicFailure.diagnostic(error, VoiceMicFailure.Phase.FINALIZE)}")
                } finally {
                    try {
                        if (attempted) fallback()
                    } finally {
                        try {
                            ended()
                        } finally {
                            done.countDown()
                        }
                    }
                }
            }
        }, "hu-mic-probe").apply {
            isDaemon = true
            start()
        }
    }

    private fun running(): Boolean = synchronized(lock) { !stopped }

    fun awaitClosed(timeoutMs: Long): Boolean = done.await(timeoutMs, TimeUnit.MILLISECONDS)

    override fun close() {
        synchronized(lock) {
            if (stopped) return
            stopped = true
            try {
                resources?.unblock()
            } catch (error: Exception) {
                log("HUMIC: unblock-failed ${VoiceMicFailure.diagnostic(error, VoiceMicFailure.Phase.UNBLOCK)}")
            }
            resources = null
        }
    }
}
