package io.github.shaonialife.cardeck.shizuku

import java.io.Closeable

/** Owns one dynamic route, including partially failed registration/recorder startup. */
internal class PolicyLoopbackCapture(
    private val platform: Platform,
    private val beforeRouteRelease: () -> Unit,
) : Closeable {
    data class Request(
        val usages: List<Int>,
        val routeFlags: Int,
        val sampleRate: Int,
    )

    interface Platform {
        fun register(request: Request): String

        fun createRecord(
            address: String,
            sampleRate: Int,
        )

        fun startRecord()

        fun read(pcm: ByteArray): Int

        fun releaseRecord()

        fun unregister()

        fun awaitRouteRemoval()
    }

    var closed = false
        private set
    private var registered = false
    private var recorderCreated = false
    private var pauseCompleted = false
    private var started = false

    @Synchronized
    fun start(sampleRate: Int) {
        require(sampleRate == 44100) { "Policy loopback validated only at 44100 Hz" }
        check(!started && !closed) { "Capture is single-use" }
        started = true
        try {
            // Registration may throw AFTER the service accepted the route.
            registered = true
            val address = platform.register(Request(listOf(1, 14, 12), 2, sampleRate))
            check(address.isNotEmpty() && address != "0") { "Policy requires a dynamic nonzero address" }
            recorderCreated = true
            platform.createRecord(address, sampleRate)
            platform.startRecord()
        } catch (failure: Throwable) {
            runCatching { close() }.onFailure { failure.addSuppressed(it) }
            throw failure
        }
    }

    @Synchronized
    fun read(pcm: ByteArray): Int {
        check(started && recorderCreated && !closed)
        return platform.read(pcm)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        if (registered && !pauseCompleted) {
            beforeRouteRelease()
            pauseCompleted = true
        }
        if (recorderCreated) {
            platform.releaseRecord()
            recorderCreated = false
        }
        if (registered) {
            platform.unregister()
            // LOS may discard native removeMixes failure: Java/Binder success is insufficient.
            platform.awaitRouteRemoval()
            registered = false
        }
        closed = true
    }
}
