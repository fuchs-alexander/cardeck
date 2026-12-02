package io.github.shaonialife.cardeck.airplay

import io.github.shaonialife.cardeck.BuildConfig
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/*
 * 控制通道出站即时冲洗（BMW NBT EVO「~10s EOF」根因修复，2026-12-02）。
 *
 * 根因：`sendIap()` 只把 iAP2 字节交给 Rust 出站缓冲（nativeAirplaySendIapControl），
 * 真正写控制 socket 的只有会话泵——多数情况下要等泵 read() 的 soTimeout（1s）到期。
 * 车机隧道链每一步都要等我方这一跳 → 一步 ~1s，链走到首个 0xFFFB 要 8.5–10.1s
 * （iPhone ~2.3s），车机看门狗 ~10.04s 拆会话。车机自己回包 2–7ms。
 *
 * 修复：入队后立即在独立线程「ctrl-flush」上冲洗（不在 Rust 回调线程上取 Kotlin 锁），
 * 且 take+write 在 rtspWriteLock 内原子化（并发冲洗时写网序 == Rust 出队序 == nonce 序，
 * 同 pumpEventOutbound 2026-11-04 的结论）。
 *
 * 开关（仅 debug 包可改；release 恒为 [ControlFlushSettings.DEFAULTS]）：
 * - `debug.cardeck.iap_flush`        1（默认，修复）/ 0（旧行为：不即时冲洗、锁外 take）
 * - `debug.cardeck.ctrl_poll_ms`     泵 read 超时，默认 1000，夹到 20..1000
 * - `debug.cardeck.ctrl_drain_trace` 0（默认）/ 1：每次实际冲洗打 `CTRLDRAIN` 行
 */
class ControlFlushSettings(
    val iapFlush: Boolean,
    val pollMs: Int,
    val drainTrace: Boolean,
) {
    fun summary(): String = "poll=${pollMs}ms flush=${if (iapFlush) 1 else 0}"

    companion object {
        const val DEFAULT_POLL_MS = 1_000
        const val MIN_POLL_MS = 20
        const val MAX_POLL_MS = 1_000

        val DEFAULTS = ControlFlushSettings(iapFlush = true, pollMs = DEFAULT_POLL_MS, drainTrace = false)

        fun read(): ControlFlushSettings {
            if (!BuildConfig.DEBUG) return DEFAULTS
            val getter =
                runCatching {
                    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                }.getOrNull() ?: return DEFAULTS
            return fromProperties { key -> runCatching { getter.invoke(null, key) as? String }.getOrNull() }
        }

        fun fromProperties(get: (String) -> String?): ControlFlushSettings {
            fun property(key: String): String? = get("debug.cardeck.$key")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

            val flush =
                when (property("iap_flush")) {
                    "0", "off", "false" -> false
                    else -> true
                }
            val poll =
                property("ctrl_poll_ms")
                    ?.toIntOrNull()
                    ?.let { v -> if (v < 0) null else v.coerceIn(MIN_POLL_MS, MAX_POLL_MS) }
                    ?: DEFAULT_POLL_MS
            val trace =
                when (property("ctrl_drain_trace")) {
                    "1", "on", "true" -> true
                    else -> false
                }
            return ControlFlushSettings(flush, poll, trace)
        }
    }
}

/**
 * 控制通道出站排空：取 Rust 出站 → 写 socket。
 * [atomic]=true：take 与 write 同在 [lock] 内（修复）；false：旧形态（锁外 take、锁内 write）。
 * 写网异常原样抛出（调用方各自的旧处理不变）。返回实际写出的字节（无 = null）。
 */
class ControlOutboundDrainer(
    private val lock: Any,
) {
    fun drain(
        atomic: Boolean,
        take: () -> ByteArray?,
        write: (ByteArray) -> Unit,
    ): ByteArray? {
        if (atomic) {
            synchronized(lock) {
                val bytes = take()?.takeIf { it.isNotEmpty() } ?: return null
                write(bytes)
                return bytes
            }
        }
        val bytes = take()?.takeIf { it.isNotEmpty() } ?: return null
        synchronized(lock) { write(bytes) }
        return bytes
    }
}

/**
 * 合并式冲洗调度：突发多次 [request] 只排一个任务；任务开始前清标志，
 * 因此任务运行中新到的请求必再排一轮（不会漏掉最后一次入队）。
 * 任务异常 / 执行器拒绝都交 [onError]，不吞、不卡死标志。
 */
class CoalescingFlush(
    private val executor: Executor,
    private val onError: (Throwable) -> Unit = {},
    private val task: () -> Unit,
) {
    private val pending = AtomicBoolean(false)

    fun request() {
        if (!pending.compareAndSet(false, true)) return
        try {
            executor.execute {
                pending.set(false)
                try {
                    task()
                } catch (t: Throwable) {
                    onError(t)
                }
            }
        } catch (t: Throwable) {
            pending.set(false)
            onError(t)
        }
    }
}

/**
 * 冲洗执行器：单线程、core=0——空闲 keepAlive 后线程自行退出，下个请求再起。
 * **不随 close() 关闭**：runFlow 每轮 connect 前都调 close()，关执行器会让整条连接
 * 的即时冲洗失效（execute 被拒，2026-12-02 审查）。也因此无需 shutdown 防线程泄漏。
 */
object ControlFlushExecutors {
    const val DEFAULT_KEEP_ALIVE_MS = 10_000L

    fun create(
        threadName: String,
        keepAliveMs: Long = DEFAULT_KEEP_ALIVE_MS,
    ): java.util.concurrent.ThreadPoolExecutor =
        java.util.concurrent.ThreadPoolExecutor(
            0,
            1,
            keepAliveMs,
            java.util.concurrent.TimeUnit.MILLISECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        ) { r -> Thread(r, threadName).apply { isDaemon = true } }
}

object CtrlDrainTrace {
    fun format(
        sinceConnectMs: Long?,
        bytes: Int,
        reason: String,
    ): String {
        val at = sinceConnectMs?.let { EofRound.fmtSecs(it) } ?: "-"
        return "CTRLDRAIN $at ${bytes}B grund=$reason"
    }
}

/** 每轮按原因计数（EOFEXP 汇总 `drains=[iap:n,poll:m,…]`）。 */
class CtrlDrainStats {
    private val counts = LinkedHashMap<String, Int>()

    fun note(reason: String) {
        synchronized(counts) { counts[reason] = (counts[reason] ?: 0) + 1 }
    }

    fun summary(): String = synchronized(counts) { "drains=[" + counts.entries.joinToString(",") { "${it.key}:${it.value}" } + "]" }
}
