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
    private val execute: (String) -> Boolean,
    private val log: (String) -> Unit,
) {
    private val policy = SteeringAssistantPolicy()
    private val pending = AtomicBoolean(false)

    fun onCommand(command: Map<*, *>) {
        if (command["type"] != "requestSiri") return
        val action = (command["params"] as? Map<*, *>)?.get("siriAction")
        if (!policy.activate(command, enabled() && active(), now())) {
            log("ASSIST: 车机语音请求 action=$action，未派发（关闭、预热、释放、未知或重复）")
            return
        }
        if (!pending.compareAndSet(false, true)) {
            log("ASSIST: 上次助手请求尚未结束，忽略重复请求")
            return
        }
        try {
            enqueue {
                try {
                    if (!enabled() || !active()) {
                        log("ASSIST: 设置或会话已变化，取消待发助手请求")
                    } else {
                        val ok = execute("input keyevent KEYCODE_ASSIST")
                        log(
                            if (ok) {
                                "ASSIST: 已发送 Android 助手键；不代表语音模式已启动"
                            } else {
                                "ASSIST: Android 助手键发送失败"
                            },
                        )
                    }
                } catch (_: Exception) {
                    log("ASSIST: Android 助手请求执行异常")
                } finally {
                    pending.set(false)
                }
            }
        } catch (_: Exception) {
            pending.set(false)
            log("ASSIST: Android 助手请求无法加入后台队列")
        }
    }
}
