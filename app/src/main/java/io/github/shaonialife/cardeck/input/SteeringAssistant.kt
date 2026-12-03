package io.github.shaonialife.cardeck.input

import java.util.concurrent.atomic.AtomicBoolean

/** 每条事件连接独立持有；只处理有定义的按下，不把状态镜像或预热当作启动。 */
class SteeringAssistantPolicy {
    private var held = false
    private var lastActivation: Long? = null

    @Synchronized
    fun activate(
        command: Map<*, *>,
        enabled: Boolean,
        now: Long,
    ): Boolean {
        if (command["type"] != "requestSiri") return false
        val raw = (command["params"] as? Map<*, *>)?.get("siriAction")
        val action =
            when (raw) {
                is Int -> raw.toLong()
                is Long -> raw
                else -> return false
            }
        when (action) {
            3L -> held = false
            2L -> {
                if (!enabled || held) return false
                held = true
                val previous = lastActivation
                if (previous != null && now - previous < 1000L) return false
                lastActivation = now
                return true
            }
        }
        return false
    }
}

class SteeringAssistantDispatcher(
    private val enabled: () -> Boolean,
    private val active: () -> Boolean,
    private val now: () -> Long,
    private val enqueue: (() -> Unit) -> Unit,
    private val launch: () -> Boolean,
    private val execute: (String) -> Boolean,
    private val log: (String) -> Unit,
    private val beforeVoice: () -> Boolean = { true },
    private val afterVoice: (Long) -> Unit = {},
    private val pauseMusic: () -> Unit = {},
    private val abortMusicBeforeKey: () -> Unit = {},
    private val abandonMusicAfterKey: () -> Unit = {},
    private val voiceReady: () -> Boolean = { true },
) {
    private val policy = SteeringAssistantPolicy()
    private val pending = AtomicBoolean(false)

    fun onCommand(command: Map<*, *>) {
        if (command["type"] != "requestSiri") return
        val receivedAt = now()
        val action = (command["params"] as? Map<*, *>)?.get("siriAction")
        log("ASSIST: 收到车机语音请求 action=$action 接收时刻=${receivedAt}ms（单调时钟）")
        if (!policy.activate(command, enabled() && active(), receivedAt)) {
            log("ASSIST: 车机语音请求 action=$action，未派发（关闭、预热、释放、未知或重复）")
            return
        }
        if (!pending.compareAndSet(false, true)) {
            log("ASSIST: 上次助手请求尚未结束，忽略重复请求")
            return
        }
        try {
            val queuedAt = now()
            log("ASSIST: 排队时刻=${queuedAt}ms 接收到排队=${queuedAt - receivedAt}ms（单调时钟）")
            enqueue {
                var stage = "派发"
                var musicAttempted = false
                var keyAttempted = false
                var voiceHandled = false
                try {
                    val dispatchedAt = now()
                    log(
                        "ASSIST: 派发时刻=${dispatchedAt}ms 排队耗时=${dispatchedAt - queuedAt}ms " +
                            "接收到派发=${dispatchedAt - receivedAt}ms（单调时钟）",
                    )
                    if (!enabled() || !active()) {
                        log("ASSIST: 设置或会话已变化，取消待发助手请求")
                    } else {
                        stage = "启动"
                        val launchStart = now()
                        log("ASSIST: 启动开始=${launchStart}ms（单调时钟，含默认助手解析）")
                        val launched =
                            try {
                                launch()
                            } finally {
                                val launchEnd = now()
                                log("ASSIST: 启动结束=${launchEnd}ms 启动耗时=${launchEnd - launchStart}ms（单调时钟）")
                            }
                        if (!launched) {
                            log("ASSIST: 车机启动未成功，取消助手键")
                        } else if (!enabled() || !active()) {
                            log("ASSIST: 启动期间设置或会话已变化，取消助手键")
                        } else if (!run {
                                stage = "任务快照"
                                beforeVoice()
                            } ||
                            !enabled() ||
                            !active()
                        ) {
                            log("ASSIST: 助手键前检查失败或会话已变化，取消助手键")
                        } else {
                            stage = "音乐暂停"
                            musicAttempted = true
                            val pauseStart = now()
                            log("ASSIST: 音乐暂停开始=${pauseStart}ms（单调时钟）")
                            try {
                                pauseMusic()
                            } finally {
                                val pauseEnd = now()
                                log("ASSIST: 音乐暂停结束=${pauseEnd}ms 暂停确认耗时=${pauseEnd - pauseStart}ms（单调时钟）")
                            }
                            stage = "助手键前复核"
                            if (!enabled() || !active() || !voiceReady()) {
                                log("ASSIST: 音乐暂停期间会话或目标归属已变化，未发送助手键")
                                return@enqueue
                            }
                            stage = "助手键"
                            val keyStart = now()
                            var keyFinishedAt = keyStart
                            log("ASSIST: 助手键开始=${keyStart}ms（单调时钟）")
                            val ok =
                                try {
                                    keyAttempted = true
                                    execute("input keyevent KEYCODE_ASSIST")
                                } finally {
                                    val keyEnd = now()
                                    keyFinishedAt = keyEnd
                                    log("ASSIST: 助手键结束=${keyEnd}ms 助手键耗时=${keyEnd - keyStart}ms（单调时钟）")
                                }
                            log(
                                if (ok) {
                                    "ASSIST: 已发送 Android 助手键；不代表语音模式已启动或显示于车机"
                                } else {
                                    "ASSIST: Android 助手键发送失败"
                                },
                            )
                            if (ok && enabled() && active()) {
                                stage = "任务迁移"
                                afterVoice(keyFinishedAt)
                                voiceHandled = true
                            }
                        }
                    }
                } catch (error: Exception) {
                    log("ASSIST: Android 助手请求执行异常 阶段=$stage 异常类型=${error.javaClass.simpleName}")
                } finally {
                    try {
                        if (musicAttempted && !voiceHandled) {
                            if (keyAttempted) abandonMusicAfterKey() else abortMusicBeforeKey()
                        }
                    } catch (error: Exception) {
                        log("ASSIST: 音乐恢复权清理异常 阶段=启动收尾 异常类型=${error.javaClass.simpleName}")
                    } finally {
                        pending.set(false)
                    }
                }
            }
        } catch (error: Exception) {
            pending.set(false)
            log("ASSIST: Android 助手请求无法加入后台队列 阶段=入队 异常类型=${error.javaClass.simpleName}")
        }
    }
}
