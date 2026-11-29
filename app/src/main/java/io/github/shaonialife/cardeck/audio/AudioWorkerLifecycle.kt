package io.github.shaonialife.cardeck.audio

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One audio session owns its workers until they have actually terminated.
 *
 * Cleanup never joins on the calling capture/pacer/Binder thread. In particular, a worker may call
 * stop from EOF/finally while another stop is already in progress. A timed-out join is diagnostic,
 * NOT permission to invalidate a MediaCodec/AudioRecord buffer still in use.
 */
internal class AudioWorkerLifecycle(
    private val unblock: () -> Unit,
    private val release: () -> Unit,
    private val log: (String) -> Unit,
    private val joinWarningMillis: Long = 1_000,
    /**
     * Läuft genau einmal im Stop-Gewinner, direkt nach dem CAS und VOR running=false,
     * Worker-Interrupt und [unblock] (Quellen-/Routenfreigabe): Medien zuerst pausieren,
     * sonst fällt Musik auf den Handy-Lautsprecher (8T 29.11. 21:48). Nicht unter
     * [publication] oder dem Encoder-Monitor; parallele externe stop() warten über die Hostphase.
     */
    private val beforeStop: () -> Unit = {},
) {
    val running = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)
    private val publication = Any()
    private val workers = mutableListOf<Thread>()
    private val hostPhaseDone = CountDownLatch(1)
    private val workerCaller = ThreadLocal<Boolean>()
    private val stopOwner = ThreadLocal<Boolean>()
    private var started = false

    /** Serializes resource publication against cleanup; a sender is deliberately single-use. */
    fun start(setup: () -> Boolean): Boolean {
        val success =
            try {
                synchronized(publication) {
                    if (stopping.get()) return@synchronized false
                    if (started) return@synchronized running.get()
                    started = true
                    running.set(true)
                    if (stopping.get()) {
                        running.set(false)
                        false
                    } else {
                        setup()
                    }
                }
            } catch (error: Throwable) {
                // Never await the winning stop's host phase while holding publication:
                // that stop must first acquire it to snapshot the workers.
                stop()
                throw error
            }
        if (!success || stopping.get()) {
            stop()
            return false
        }
        return true
    }

    /** Register BEFORE starting: an immediate EOF cannot outrun worker publication. */
    fun launch(
        name: String,
        stopOnExit: Boolean = true,
        action: () -> Unit,
    ) {
        synchronized(publication) {
            if (stopping.get()) return
            val worker =
                Thread(
                    {
                        workerCaller.set(true)
                        try {
                            if (running.get()) action()
                        } finally {
                            try {
                                if (stopOnExit) stop()
                            } finally {
                                workerCaller.remove()
                            }
                        }
                    },
                    name,
                )
            worker.isDaemon = true
            workers += worker
            worker.start()
        }
    }

    fun stop() {
        if (!stopping.compareAndSet(false, true)) {
            awaitHostPhaseIfExternal()
            return
        }
        stopOwner.set(true)
        var owned = emptyList<Thread>()
        try {
            runCatching { beforeStop() }
            running.set(false)
            // Keep source-close / onStopped synchronous: an old sender must not stop the next
            // session's SUBMIX helper after its caller has already returned and started a new one.
            owned = synchronized(publication) { workers.toList() }
            owned.forEach { it.interrupt() }
            unblock()
        } finally {
            hostPhaseDone.countDown()
            stopOwner.remove()
            reap(owned)
        }
    }

    /** No worker joins here: only the old source/host shutdown must precede a new session. */
    private fun awaitHostPhaseIfExternal() {
        if (workerCaller.get() == true || stopOwner.get() == true) return
        var interrupted = false
        while (true) {
            try {
                hostPhaseDone.await()
                break
            } catch (_: InterruptedException) {
                // Preserve cancellation, but never let it bypass the old helper's host callback.
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    private fun reap(owned: List<Thread>) {
        Thread(
            {
                synchronized(publication) { /* Startup has finished publishing partial resources. */ }
                for (worker in owned) {
                    while (worker.isAlive) {
                        worker.join(joinWarningMillis)
                        if (worker.isAlive) {
                            log("AUDIO: stop wartet auf ${worker.name}; Ressourcen bleiben bis Thread-Ende erhalten")
                        }
                    }
                }
                release()
                synchronized(publication) { workers.clear() }
            },
            "audio-cleanup",
        ).apply {
            isDaemon = true
            start()
        }
    }
}
