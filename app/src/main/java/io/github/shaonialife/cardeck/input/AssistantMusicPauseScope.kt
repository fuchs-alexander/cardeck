package io.github.shaonialife.cardeck.input

class AssistantMusicPauseScope(
    private val ownerFactory: () -> AssistantMusicPauseOwner,
    private val presence: (AssistantVoiceTask) -> AssistantVoicePresence,
    private val schedule: (() -> Boolean, () -> Unit) -> AutoCloseable,
    private val log: (String) -> Unit = {},
    private val noVoice: () -> Boolean = { false },
) {
    private val lock = Any()
    private var alive = true
    private var owner: AssistantMusicPauseOwner? = null
    private var watcher: AutoCloseable? = null

    fun beforeKey() {
        stopCurrent()
        val current =
            synchronized(lock) {
                if (!alive) return
                ownerFactory().also { owner = it }
            }
        current.beforeKey()
        if (current.needsMonitoring()) startWatch(current)
    }

    fun abortBeforeKey() {
        val current = synchronized(lock) { owner }
        try {
            val proof = current?.needsRollbackProof() == true && noVoice()
            current?.abortBeforeKey(proof)
        } finally {
            if (current != null) stopCurrent(current)
        }
    }

    fun abandonAfterKey() = stopCurrent()

    fun voiceStarted(task: AssistantVoiceTask?) {
        val current = synchronized(lock) { owner } ?: return
        current.voiceStarted(task)
        if (!current.watching()) {
            stopCurrent(current)
        }
    }

    private fun startWatch(current: AssistantMusicPauseOwner) {
        val watching =
            schedule({
                val owns = synchronized(lock) { alive && owner === current }
                if (!owns || !current.needsMonitoring()) {
                    false
                } else {
                    try {
                        val voice = current.task()
                        current.tick(if (voice == null) AssistantVoicePresence.UNKNOWN else presence(voice))
                    } catch (error: Exception) {
                        log("ASSIST: 音乐观察异常 阶段=任务结束轮询 异常类型=${error.javaClass.simpleName}")
                        current.invalidate()
                    }
                    current.needsMonitoring()
                }
            }, {
                log("ASSIST: 音乐恢复权达到独立 5 分钟看门狗上限，不盲目恢复")
                stopCurrent(current)
            })
        val keep =
            synchronized(lock) {
                if (alive && owner === current && current.needsMonitoring()) {
                    watcher = watching
                    true
                } else {
                    false
                }
            }
        if (!keep) watching.close()
    }

    private fun stopCurrent(expected: AssistantMusicPauseOwner? = null) {
        val old =
            synchronized(lock) {
                if (expected != null && owner !== expected) return
                (owner to watcher).also {
                    owner = null
                    watcher = null
                }
            }
        old.first?.invalidate()
        old.second?.close()
    }

    fun invalidate() {
        synchronized(lock) { alive = false }
        stopCurrent()
    }
}
