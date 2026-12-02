package io.github.shaonialife.cardeck.airplay

import io.github.shaonialife.cardeck.BuildConfig
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/*
 * BMW NBT EVO「~10s EOF」实验（2026-12-02，仅 debug 包，`debug.cardeck.*` 属性）。
 *
 * 背景（30 轮日志）：车机在事件通道连上后约 10.05s 发 EOF 拆会话——条件是
 * 隧道 iAP2 链在此之前没走到 0x5703 之后的 56–58B 那条车机消息。WAVE
 * （车机 AA03 → 我方通知波）晚于 ~4.8s 必断、早于 ~4.2s 必稳。
 * 假设 A：前几秒的编码器/音频/媒体负载拖慢了车机侧节拍。
 *
 * 闸门信号 = 隧道会话 EventSink 镜像到 Kotlin 的车机 **0xAA03**
 * （AuthenticationResponse）。Rust 的 `FW-FLOW: notification wave` 与
 * `FW-FLOW: plan complete` 在同一次 dispatch 里紧随 AA03 打出（60 轮隧道
 * 记录全部同毫秒，BT 链同样）；Rust 的 PHASE1_DONE(-3) 流程事件在全部
 * 真车日志里从未到达 Kotlin，不能用。
 */

/** `debug.cardeck.defer_media_until_plan`：0=关（现状），1=视频+音频+媒体动作都等，2=只等音频/续播。 */
enum class MediaDeferMode(
    val code: Int,
) {
    OFF(0),
    ALL(1),
    AUDIO_ONLY(2),
}

/** `debug.cardeck.iap_trace`：隧道 iAP2 逐帧日志。默认只记事件通道连上后的 [WINDOW_MS]。 */
enum class IapTraceMode {
    OFF,
    WINDOW,
    ALL,
    ;

    fun shouldLog(sinceConnectMs: Long): Boolean =
        when (this) {
            OFF -> false
            WINDOW -> sinceConnectMs <= WINDOW_MS
            ALL -> true
        }

    companion object {
        const val WINDOW_MS = 30_000L
    }
}

class EofExpSettings(
    val mode: MediaDeferMode,
    val timeoutMs: Long,
    val iapTrace: IapTraceMode,
    /** false = release：不建时间线、不打 EOFEXP/IAPTRACE、不推迟。 */
    val active: Boolean = true,
    /** `debug.cardeck.answer_comm`（实验 B，见 AnswerCommExperiment.kt）。 */
    val answerComm: AnswerCommMode = AnswerCommMode.OFF,
) {
    companion object {
        const val DEFAULT_TIMEOUT_MS = 3_000L
        const val MAX_TIMEOUT_MS = 9_000L

        /** release 包：一切照旧，不打逐帧日志。 */
        val DISABLED = EofExpSettings(MediaDeferMode.OFF, DEFAULT_TIMEOUT_MS, IapTraceMode.OFF, active = false)

        fun read(): EofExpSettings {
            if (!BuildConfig.DEBUG) return DISABLED
            val getter =
                runCatching {
                    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                }.getOrNull()
            return fromProperties { key -> runCatching { getter?.invoke(null, key) as? String }.getOrNull() }
        }

        fun fromProperties(get: (String) -> String?): EofExpSettings {
            fun property(key: String): String? = get("debug.cardeck.$key")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

            val mode =
                when (property("defer_media_until_plan")) {
                    "1" -> MediaDeferMode.ALL
                    "2" -> MediaDeferMode.AUDIO_ONLY
                    else -> MediaDeferMode.OFF
                }
            val timeout =
                property("defer_media_timeout_ms")
                    ?.toLongOrNull()
                    ?.takeIf { it >= 0 }
                    ?.coerceAtMost(MAX_TIMEOUT_MS)
                    ?: DEFAULT_TIMEOUT_MS
            val trace =
                when (property("iap_trace")) {
                    "0", "off", "false" -> IapTraceMode.OFF
                    "1", "on", "true", "all" -> IapTraceMode.ALL
                    else -> IapTraceMode.WINDOW
                }
            return EofExpSettings(mode, timeout, trace, answerComm = AnswerCommMode.fromProperty(property("answer_comm")))
        }
    }
}

/** iAP2 链路帧解析（只为日志：FF 5A 帧头 9B + 载荷；控制会话载荷 40 40 len16 msgId16）。 */
object Iap2FrameParser {
    enum class Kind { MARKER, LINK, UNKNOWN }

    class Frame(
        val kind: Kind,
        val length: Int,
        val control: Int = 0,
        val seq: Int = 0,
        val ack: Int = 0,
        val session: Int = 0,
        val msgId: Int? = null,
        private val hasPayload: Boolean = false,
    ) {
        fun describe(): String =
            when (kind) {
                Kind.MARKER -> "marker"
                Kind.UNKNOWN -> "?${length}B"
                Kind.LINK ->
                    when {
                        msgId != null -> "%04x".format(msgId)
                        control and 0x80 != 0 -> "syn"
                        control and 0x10 != 0 -> "rst"
                        !hasPayload -> "ack"
                        else -> "s$session-cont"
                    }
            }
    }

    private const val HEADER = 9

    fun parse(bytes: ByteArray): List<Frame> {
        val out = ArrayList<Frame>()
        var off = 0
        while (off < bytes.size) {
            val remaining = bytes.size - off
            val b0 = u8(bytes, off)
            if (b0 == 0xFF && remaining >= 6 && u8(bytes, off + 1) == 0x55) {
                out += Frame(Kind.MARKER, 6)
                off += 6
                continue
            }
            if (b0 != 0xFF || remaining < HEADER || u8(bytes, off + 1) != 0x5A) {
                out += Frame(Kind.UNKNOWN, remaining)
                break
            }
            val len = (u8(bytes, off + 2) shl 8) or u8(bytes, off + 3)
            if (len < HEADER) {
                out += Frame(Kind.UNKNOWN, remaining)
                break
            }
            val hasPayload = len > HEADER
            val p = off + HEADER
            val msgId =
                if (hasPayload && p + 6 <= bytes.size) sessionMessageId(bytes.copyOfRange(p, p + 6)) else null
            out +=
                Frame(
                    Kind.LINK,
                    len,
                    control = u8(bytes, off + 4),
                    seq = u8(bytes, off + 5),
                    ack = u8(bytes, off + 6),
                    session = u8(bytes, off + 7),
                    msgId = msgId,
                    hasPayload = hasPayload,
                )
            off += len
        }
        return out
    }

    /** 完整控制会话消息（40 40 len16 msgId16 …）的 msgId；非该形态返回 null。 */
    fun sessionMessageId(frame: ByteArray): Int? {
        if (frame.size < 6 || u8(frame, 0) != 0x40 || u8(frame, 1) != 0x40) return null
        return (u8(frame, 4) shl 8) or u8(frame, 5)
    }

    fun describeAll(bytes: ByteArray): String = parse(bytes).joinToString(",") { it.describe() }

    private fun u8(
        b: ByteArray,
        i: Int,
    ): Int = b[i].toInt() and 0xFF
}

/** 一次性闸门：首个 [signal] 打开（原因保留首个），[await] 最多等 timeoutMs。 */
class MediaPlanGate {
    class Result(
        val reason: String,
        val waitedMs: Long,
        val timedOut: Boolean,
    )

    private val latch = CountDownLatch(1)

    @Volatile
    private var reason: String? = null

    val isOpen: Boolean get() = latch.count == 0L

    fun signal(why: String) {
        synchronized(this) {
            if (reason == null) reason = why
        }
        latch.countDown()
    }

    fun await(timeoutMs: Long): Result {
        val start = System.nanoTime()
        val opened =
            try {
                timeoutMs > 0 && latch.await(timeoutMs, TimeUnit.MILLISECONDS) || latch.count == 0L
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                latch.count == 0L
            }
        val waited = (System.nanoTime() - start) / 1_000_000
        return if (opened) Result(reason ?: "?", waited, false) else Result("timeout", waited, true)
    }
}

/** 单轮时间线（相对事件通道连上的时刻），供 `EOFEXP:` 汇总行。 */
class EofRound(
    val mode: MediaDeferMode,
    /** 实验 B 模式码（`answer=` 字段）。 */
    val answerMode: Int = 0,
    /** 控制通道冲洗字段（`poll=…ms flush=… drains=[…]`；null = 不打）。 */
    private val ctrl: (() -> String)? = null,
    private val now: () -> Long,
) {
    private val answers = ArrayList<String>()

    /** 实验 B：记一次 0x4155/0x4158 应答（rc=null = 未发/异常）。 */
    fun noteAnswer(
        answerId: Int,
        rc: Int?,
    ) {
        val at = fmt(rel(now()))
        synchronized(answers) { answers += "%04x@%s rc=%s".format(answerId, at, rc?.toString() ?: "-") }
    }

    val connectAtMs: Long = now()

    @Volatile private var planAt: Long? = null

    @Volatile private var recordAt: Long? = null

    @Volatile private var encAt: Long? = null

    @Volatile private var audioAt: Long? = null

    @Volatile private var eofAt: Long? = null

    private val rx = ArrayList<String>()
    private var rxDropped = 0

    fun sinceConnectMs(): Long = now() - connectAtMs

    /** 返回 true = 本次是该轮首个 AA03（plan/wave 时刻）。 */
    fun noteRx(
        msgId: Int,
        len: Int,
    ): Boolean {
        synchronized(rx) {
            if (rx.size < MAX_RX) rx += "%04x:%d".format(msgId, len) else rxDropped++
        }
        if (msgId == AUTH_RESPONSE && planAt == null) {
            planAt = now()
            return true
        }
        return false
    }

    fun markRecord() {
        if (recordAt == null) recordAt = now()
    }

    fun markEncoder() {
        if (encAt == null) encAt = now()
    }

    fun markAudio() {
        if (audioAt == null) audioAt = now()
    }

    fun markEof() {
        if (eofAt == null) eofAt = now()
    }

    private fun rel(t: Long?): Double? = t?.let { (it - connectAtMs) / 1000.0 }

    fun planSecs(): Double? = rel(planAt)

    fun recordSecs(): Double? = rel(recordAt)

    fun encSecs(): Double? = rel(encAt)

    private fun fmt(v: Double?): String = v?.let { "%.3fs".format(java.util.Locale.ROOT, it) } ?: "-"

    fun summary(): String {
        val list =
            synchronized(rx) {
                rx.joinToString(",") + if (rxDropped > 0) "…+$rxDropped" else ""
            }
        val plan = fmt(planSecs())
        val answer =
            if (answerMode == 0) {
                "0"
            } else {
                synchronized(answers) { "$answerMode:[" + answers.joinToString(",") + "]" }
            }
        val ctrlPart = ctrl?.let { " " + it() } ?: ""
        return "EOFEXP: mode=${mode.code} wave=$plan plan=$plan record=${fmt(recordSecs())} " +
            "enc=${fmt(encSecs())} audio=${fmt(rel(audioAt))} eof=${fmt(rel(eofAt))} answer=$answer$ctrlPart iap_rx=[$list]"
    }

    companion object {
        /** 车机 AuthenticationResponse——Rust 收到即发通知波并记 plan complete。 */
        const val AUTH_RESPONSE = 0xAA03
        const val MAX_RX = 64

        fun fmtSecs(ms: Long): String = "%+.3fs".format(java.util.Locale.ROOT, ms / 1000.0)
    }
}
