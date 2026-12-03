package io.github.shaonialife.cardeck.audio.voicemic

import io.github.shaonialife.cardeck.input.AssistantVoicePresence
import io.github.shaonialife.cardeck.input.AssistantVoiceTask

internal class VoiceMicSpeech(
    private val active: () -> Boolean,
    private val owned: (AssistantVoiceTask) -> Boolean = { true },
    private val open: (Long, AssistantVoiceTask) -> AutoCloseable,
) : AutoCloseable {
    private var alive = true
    private var speech = 0L
    private var lastTask: AssistantVoiceTask? = null
    private var owner: AutoCloseable? = null

    // Called ONLY with the fresh, uniquely owned task returned by the real relay.
    // No requestSiri/prewarm/requestUI/speechActive path calls this method.
    fun voiceStarted(task: AssistantVoiceTask?) {
        // Ownership observation may perform a bounded dumpsys. Never hold the
        // speech lock while doing host I/O (retire must be able to close it).
        if (task == null || !active() || !owned(task)) return
        synchronized(this) {
            if (!alive || !active() || task == lastTask || owner != null) return
            lastTask = task
            owner = open(++speech, task)
        }
    }

    @Synchronized fun endCurrent() {
        owner?.close()
        owner = null
    }

    @Synchronized override fun close() {
        alive = false
        endCurrent()
    }

    class EndProof {
        private var absent = 0

        fun observe(presence: AssistantVoicePresence): Boolean {
            absent = if (presence == AssistantVoicePresence.ABSENT) absent + 1 else 0
            return absent >= 2
        }
    }
}
