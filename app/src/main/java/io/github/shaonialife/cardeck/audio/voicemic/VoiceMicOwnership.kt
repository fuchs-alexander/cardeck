package io.github.shaonialife.cardeck.audio.voicemic

internal class VoiceMicOwnership(
    private val session: Long,
) {
    private var alive = true
    private var lastSpeech = 0L
    private var current = 0L
    private var attempted = false
    private var fallbackConsumed = false

    @Synchronized fun start(
        session: Long,
        speech: Long,
    ): Boolean {
        // Local finish does not discharge a possibly sent Main100 request.
        // Never let a newer speech overwrite that remote cleanup obligation,
        // including the interval between finish() and fallback().
        if (!alive || this.session != session || current != 0L || attempted || speech <= lastSpeech || fallbackConsumed) return false
        lastSpeech = speech
        current = speech
        attempted = false
        return true
    }

    @Synchronized fun finish(
        session: Long,
        speech: Long,
    ): Boolean {
        if (!alive || this.session != session || current != speech) return false
        current = 0L
        return true
    }

    @Synchronized fun requestAttempted(
        session: Long,
        speech: Long,
    ) {
        check(alive && this.session == session && current == speech)
        attempted = true
    }

    // Consume under the same lock, BEFORE the host action; reconnect cannot rearm this lease.
    fun fallback(
        session: Long,
        speech: Long,
        close: () -> Boolean,
    ): Boolean {
        synchronized(this) {
            if (!alive || this.session != session || lastSpeech != speech || !attempted || fallbackConsumed) return false
            current = 0L
            fallbackConsumed = true
        }
        return close()
    }

    @Synchronized fun retire() {
        alive = false
        current = 0L
    }

    companion object {
        fun enabled(
            debug: Boolean,
            read: () -> String,
        ): Boolean = debug && runCatching { read() == "1" }.getOrDefault(false)
    }
}
