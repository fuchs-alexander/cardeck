package io.github.shaonialife.cardeck.input

enum class AssistantMusicPlayback { PLAYING, PAUSED, OTHER }

data class AssistantMusicState(
    val token: Any,
    val local: Boolean,
    val playback: AssistantMusicPlayback,
)

interface AssistantMusicController {
    val token: Any
    val packageName: String

    fun state(): AssistantMusicState?

    fun observe(listener: (AssistantMusicState?) -> Unit): AutoCloseable

    fun pause()

    fun play()
}

data class AssistantVoiceTask(
    val id: Int,
    val taskToken: String,
    val activityToken: String,
    val uid: Int,
)

enum class AssistantVoicePresence { PRESENT, ABSENT, UNKNOWN, CHANGED }

class AssistantMusicPauseOwner(
    private val sessions: () -> List<AssistantMusicController>?,
    private val active: () -> Boolean,
    private val route: () -> Any?,
    private val inCall: () -> Boolean?,
    private val userVersion: () -> Long,
    private val commit: (Long, Any, () -> Unit) -> Boolean,
    private val now: () -> Long,
    private val sleep: (Long) -> Unit,
    private val log: (String) -> Unit,
) {
    private enum class Phase { NEW, PAUSING, READY, WATCHING, ENDING, CLOSED }

    private val lock = Any()
    private var phase = Phase.NEW
    private var controller: AssistantMusicController? = null
    private var subscription: AutoCloseable? = null
    private var originalRoute: Any? = null
    private var version = -1L
    private var started = 0L
    private var issued = false
    private var pauseDeadline: Long? = null
    private var acknowledgedAt: Long? = null
    private var absent = 0
    private var voice: AssistantVoiceTask? = null

    fun beforeKey() {
        synchronized(lock) {
            if (phase != Phase.NEW) return
            phase = Phase.PAUSING
        }
        try {
            originalRoute = route()
            version = userVersion()
            started = now()
            if (!safe()) {
                invalidate()
                return
            }
            val all =
                sessions() ?: run {
                    invalidate()
                    return
                }
            val states = all.distinctBy { it.token }.map { it to it.state() }
            if (states.any { it.second == null }) {
                invalidate()
                return
            }
            val playing = states.filter { it.second?.playback == AssistantMusicPlayback.PLAYING }
            val picked =
                playing
                    .singleOrNull()
                    ?.takeIf {
                        it.second?.local == true &&
                            it.second?.token == it.first.token &&
                            it.first.packageName != ClaudeAssistantTaskRelay.CLAUDE
                    }?.first ?: run {
                    invalidate()
                    return
                }
            synchronized(lock) {
                if (phase != Phase.PAUSING) return
                controller = picked
            }
            val observer =
                picked.observe { state ->
                    val receivedAt = now()
                    val bad =
                        synchronized(lock) {
                            if (phase == Phase.CLOSED) return@observe
                            if (state == null || state.token != picked.token || !state.local) {
                                true
                            } else if (phase == Phase.PAUSING) {
                                if (acknowledgedAt != null && state.playback != AssistantMusicPlayback.PAUSED) return@synchronized true
                                if (issued &&
                                    state.playback == AssistantMusicPlayback.PAUSED &&
                                    pauseDeadline?.let { receivedAt <= it } == true &&
                                    acknowledgedAt == null
                                ) {
                                    acknowledgedAt = receivedAt
                                }
                                false
                            } else {
                                state.playback != AssistantMusicPlayback.PAUSED
                            }
                        }
                    if (bad) {
                        log("ASSIST: 原媒体会话改变或销毁，撤销音乐恢复权")
                        invalidate()
                    }
                }
            val keep =
                synchronized(lock) {
                    if (phase == Phase.CLOSED) {
                        false
                    } else {
                        subscription = observer
                        true
                    }
                }
            if (!keep) {
                observer.close()
                return
            }
            if (!safe() ||
                picked.state()?.let {
                    it.token == picked.token && it.local && it.playback == AssistantMusicPlayback.PLAYING
                } != true
            ) {
                invalidate()
                return
            }
            val deadline = now() + 400L
            // 回调与读回共享截止时间；阻塞的 Binder 读回不能延长确认窗。
            synchronized(lock) {
                if (phase != Phase.PAUSING) return
                pauseDeadline = deadline
                issued = true
            }
            picked.pause()
            // pause() 返回不是确认；必须收到注册后的 PAUSED 回调并读回同一 token 的本地 PAUSED。
            var polls = 0
            while (now() <= deadline && polls++ < 42) {
                if (!safe()) break
                val paused =
                    picked.state()?.let {
                        it.token == picked.token && it.local && it.playback == AssistantMusicPlayback.PAUSED
                    } == true
                val ready =
                    synchronized(lock) {
                        if (phase != Phase.PAUSING) return
                        val ackAt = acknowledgedAt
                        val storedDeadline = pauseDeadline
                        if (ackAt != null &&
                            storedDeadline != null &&
                            ackAt <= storedDeadline &&
                            paused &&
                            now() <= storedDeadline
                        ) {
                            phase = Phase.READY
                            true
                        } else {
                            false
                        }
                    }
                if (ready) {
                    log("ASSIST: 音乐已按同一会话令牌确认暂停，保留一次恢复权")
                    return
                }
                if (now() >= deadline) break
                sleep(10L)
            }
            log("ASSIST: 音乐暂停未在 400ms 内确认，不授予恢复权")
            invalidate()
        } catch (error: Exception) {
            log("ASSIST: 音乐暂停异常 阶段=暂停确认 异常类型=${error.javaClass.simpleName}")
            invalidate()
        }
    }

    private fun safe(): Boolean =
        active() &&
            originalRoute != null &&
            route() == originalRoute &&
            userVersion() == version &&
            inCall() == false

    internal fun needsRollbackProof(): Boolean = synchronized(lock) { phase == Phase.READY }

    fun abortBeforeKey(noVoiceConfirmed: Boolean = false) {
        if (noVoiceConfirmed && needsRollbackProof()) {
            finish("助手键前安全中止且完整快照确认无语音任务")
        } else {
            invalidate()
        }
    }

    fun voiceStarted(task: AssistantVoiceTask?) {
        if (task == null) {
            invalidate()
            return
        }
        synchronized(lock) {
            if (phase != Phase.READY) return
            voice = task
            phase = Phase.WATCHING
        }
    }

    fun tick(presence: AssistantVoicePresence) {
        if (!needsMonitoring()) return
        if (!safe() || now() - started >= 300_000L || presence == AssistantVoicePresence.CHANGED) {
            log("ASSIST: 音乐恢复权已失效或达到 5 分钟上限，不盲目恢复")
            invalidate()
            return
        }
        val ended =
            synchronized(lock) {
                if (phase != Phase.WATCHING) return
                absent = if (presence == AssistantVoicePresence.ABSENT) absent + 1 else 0
                absent >= 2
            }
        if (ended) finish("自有语音任务连续两次确认为缺失")
    }

    private fun canResume(picked: AssistantMusicController): Boolean {
        if (!safe() || now() - started >= 300_000L) return false
        val own = picked.state() ?: return false
        if (own.token != picked.token || !own.local || own.playback != AssistantMusicPlayback.PAUSED) return false
        val all = sessions()?.distinctBy { it.token } ?: return false
        if (all.count { it.token == picked.token } != 1) return false
        val unchanged =
            all.all {
                val state = it.state()
                state != null &&
                    state.token == it.token &&
                    if (it.token == picked.token) {
                        state.local && state.playback == AssistantMusicPlayback.PAUSED
                    } else {
                        state.playback != AssistantMusicPlayback.PLAYING
                    }
            }
        return unchanged && safe() && now() - started < 300_000L
    }

    private fun finish(reason: String) {
        val picked =
            synchronized(lock) {
                if (phase != Phase.READY && phase != Phase.WATCHING) return
                phase = Phase.ENDING
                controller
            } ?: run {
                invalidate()
                return
            }
        try {
            val savedRoute = originalRoute ?: return
            // 调用方在代数/用户命令锁内同步执行；不把 play 延迟投递到 Handler。
            commit(version, savedRoute) {
                synchronized(lock) {
                    if (phase == Phase.ENDING && canResume(picked)) {
                        phase = Phase.CLOSED // 先消费恢复权，重复结束/回调永远不能二次 play。
                        picked.play()
                        log("ASSIST: $reason，已向原令牌发送一次恢复命令")
                    }
                }
            }
        } catch (error: Exception) {
            log("ASSIST: 音乐恢复取消 阶段=定向恢复 异常类型=${error.javaClass.simpleName}")
        } finally {
            invalidate()
        }
    }

    fun invalidate() {
        val observer =
            synchronized(lock) {
                phase = Phase.CLOSED
                voice = null
                subscription.also { subscription = null }
            }
        try {
            observer?.close()
        } catch (error: Exception) {
            log("ASSIST: 音乐回调清理异常 阶段=撤销恢复权 异常类型=${error.javaClass.simpleName}")
        }
    }

    fun task(): AssistantVoiceTask? = synchronized(lock) { voice.takeIf { phase == Phase.WATCHING } }

    internal fun needsMonitoring(): Boolean = synchronized(lock) { phase == Phase.READY || phase == Phase.WATCHING }

    fun watching(): Boolean = synchronized(lock) { phase == Phase.WATCHING }
}
