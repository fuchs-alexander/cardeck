package io.github.shaonialife.cardeck.airplay

import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/*
 * BMW NBT EVO「~10s EOF」实验 B（2026-12-02，仅 debug 包，`debug.cardeck.answer_comm`）。
 *
 * 背景：车机在 Session SETUP 后约 10s 内收不到它自己的首个 0xFFFB（Location Info）就发 EOF。
 * 在此之前隧道 iAP2 上车机按 ~1s 节拍依次发 0x5000（我方 Rust 回 0x5001）、0x4154
 * （StartCallStateUpdates）、0x4157（StartCommunicationsUpdates）、0x10DA，然后才是 0xFFFB。
 * Rust 对 0x4154/0x4157 只回链路 ACK；真 iPhone 与旧 Kotlin VirtualIap2Link（c9f33db^）
 * 分别回 0x4155 CallStateUpdate / 0x4158 CommunicationsUpdate。
 * 假设 B：车机每一步在等这条应答（等不到按 ~1s 超时推进），因而 0xFFFB 赶不上看门狗。
 *
 * 发送面：NativeBridge.nativeSessionSendControl(隧道会话句柄, 完整 40 40 帧)——Rust 负责
 * FF 5A 封帧、seq/ack、校验与重传。入站钩 NativeTunnelIap2Link.onSessionMessage 在 Rust
 * EventSink 回调里（event-reader 线程，疑似持会话锁）同步触发，所以**绝不在回调里发**，
 * 只投递到独立单线程执行器。
 */

/** `debug.cardeck.answer_comm`：0=关（现状）；1=0x4155+0x4158；2=只 0x4155；3=只 0x4158。 */
enum class AnswerCommMode(
    val code: Int,
    val answersCallState: Boolean,
    val answersCommunications: Boolean,
) {
    OFF(0, false, false),
    BOTH(1, true, true),
    CALL_STATE_ONLY(2, true, false),
    COMMUNICATIONS_ONLY(3, false, true),
    ;

    val enabled: Boolean get() = this != OFF

    /** 对车机请求 [requestId] 应回的消息 id；不回则 null。 */
    fun answerFor(requestId: Int): Int? =
        when {
            requestId == CommAnswerFrames.START_CALL_STATE_UPDATES && answersCallState ->
                CommAnswerFrames.CALL_STATE_UPDATE

            requestId == CommAnswerFrames.START_COMMUNICATIONS_UPDATES && answersCommunications ->
                CommAnswerFrames.COMMUNICATIONS_UPDATE

            else -> null
        }

    companion object {
        fun fromProperty(value: String?): AnswerCommMode =
            when (value?.trim()) {
                "1" -> BOTH
                "2" -> CALL_STATE_ONLY
                "3" -> COMMUNICATIONS_ONLY
                else -> OFF
            }
    }
}

/**
 * iAP2 控制会话消息构造（纯函数）。线格式：`40 40 len16 msgId16` + 参数
 * `[len16 含 4B 头][id16][data]`，len16 = 整条消息字节数（含 40 40 起始）。
 */
object CommAnswerFrames {
    const val START_CALL_STATE_UPDATES = 0x4154
    const val CALL_STATE_UPDATE = 0x4155
    const val START_COMMUNICATIONS_UPDATES = 0x4157
    const val COMMUNICATIONS_UPDATE = 0x4158

    fun param(
        id: Int,
        data: ByteArray,
    ): ByteArray {
        val len = 4 + data.size
        require(len <= 0xFFFF) { "param too long" }
        return byteArrayOf((len shr 8).toByte(), len.toByte(), (id shr 8).toByte(), id.toByte()) + data
    }

    fun message(
        msgId: Int,
        vararg params: ByteArray,
    ): ByteArray {
        val body = ByteArrayOutputStream()
        params.forEach { body.write(it) }
        val total = 6 + body.size()
        require(total <= 0xFFFF) { "message too long" }
        return byteArrayOf(0x40, 0x40, (total shr 8).toByte(), total.toByte(), (msgId shr 8).toByte(), msgId.toByte()) +
            body.toByteArray()
    }

    /**
     * 0x4155 CallStateUpdate「无通话」：只带参数 0x0002 = 0（Status = Disconnected），
     * 与旧 Kotlin 实现逐字节一致（`sendCsmLocked(CALL_STATE_UPDATE, param(0x0002, [0]))`）。
     * = `40 40 00 0B 41 55 00 05 00 02 00`。
     */
    fun callStateUpdateIdle(): ByteArray = message(CALL_STATE_UPDATE, param(0x0002, byteArrayOf(0)))

    /** 0x4158 参数 0x0004（运营商名，UTF-8 带 NUL）——旧常量是「无SIM卡」，此处置空串。 */
    const val COMM_PARAM_CARRIER_NAME = 0x0004

    /**
     * 0x4158 CommunicationsUpdate 空态：参数集合与顺序取自旧 Kotlin 常量
     * `MIB3_COMMUNICATIONS_UPDATE_IDLE`（真车抓包派生），逐项保留取值，只把
     * 0x0004 运营商名从「无SIM卡」（e6 97 a0 53 49 4d e5 8d a1 00）换成空串（00）——
     * 中性、不带中文，且参数个数/顺序与已知可用形态一致（车机解析器若按位置读不受影响）。
     * 0x0003 旧常量本就没有，不补。
     */
    fun communicationsUpdateIdle(): ByteArray =
        message(
            COMMUNICATIONS_UPDATE,
            param(0x0000, byteArrayOf(1)),
            param(0x0001, byteArrayOf(6)),
            param(0x0002, byteArrayOf(0)),
            param(COMM_PARAM_CARRIER_NAME, byteArrayOf(0)),
            param(0x0005, byteArrayOf(1)),
            param(0x0006, byteArrayOf(1)),
            param(0x0007, byteArrayOf(0)),
            param(0x0008, byteArrayOf(0)),
            param(0x0009, byteArrayOf(0)),
            param(0x000A, byteArrayOf(0)),
            param(0x000B, byteArrayOf(0)),
            param(0x000C, byteArrayOf(1)),
            param(0x000D, byteArrayOf(0)),
            param(0x000E, byteArrayOf(0)),
            param(0x000F, byteArrayOf(0)),
            param(0x0010, byteArrayOf(0)),
            param(0x0011, byteArrayOf(0)),
        )

    fun frameFor(answerId: Int): ByteArray? =
        when (answerId) {
            CALL_STATE_UPDATE -> callStateUpdateIdle()
            COMMUNICATIONS_UPDATE -> communicationsUpdateIdle()
            else -> null
        }
}

/**
 * 每条隧道 iAP2 会话一个实例（= 每会话、每 msgId 至多答一次）。
 *
 * [onSessionMessage] 在 Rust 回调线程上调用：只做判定 + 投递，不碰 JNI。
 * 执行器线程上 [send] 返回 null = 会话已关（句柄 0），不发。
 */
class AnswerCommResponder(
    val mode: AnswerCommMode,
    private val executor: Executor,
    /** 在执行器线程调用：会话仍活着就发并返回 Rust 返回码；已关返回 null。 */
    private val send: (ByteArray) -> Int?,
    private val log: (String) -> Unit,
    /** 相对 t0 的毫秒（日志用；无时间线则 null）。 */
    private val sinceMs: () -> Long?,
    private val onSent: (answerId: Int, rc: Int?) -> Unit = { _, _ -> },
    /** 首个应答发出后在执行器上额外跑一次（只读诊断）。 */
    private val afterFirstSend: (() -> Unit)? = null,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val answered = ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    private var afterFirstDone = false

    /** 已投递的应答 id（按请求顺序不保证）。 */
    fun answeredIds(): Set<Int> = answered.toSet()

    /** 返回 true = 已为该请求投递一次应答。 */
    fun onSessionMessage(msgId: Int): Boolean {
        val answerId = mode.answerFor(msgId) ?: return false
        if (!answered.add(answerId)) return false
        val frame = CommAnswerFrames.frameFor(answerId) ?: return false
        executor.execute { transmit(msgId, answerId, frame) }
        return true
    }

    private fun transmit(
        requestId: Int,
        answerId: Int,
        frame: ByteArray,
    ) {
        val start = nanoTime()
        val rc = runCatching { send(frame) }
        val durMs = (nanoTime() - start) / 1_000_000
        val since = sinceMs()?.let { EofRound.fmtSecs(it) } ?: "?"
        val tag = "%04x→%04x".format(requestId, answerId)
        rc
            .onSuccess { code ->
                if (code == null) {
                    log("ANSWERCOMM: skip $since [$tag] mode=${mode.code} 会话已关，未发送")
                } else {
                    log(
                        "ANSWERCOMM: tx $since ${frame.size}B [$tag] mode=${mode.code} rc=$code ok=${code > 0} " +
                            "dur=${durMs}ms hex=${frame.joinToString("") { "%02x".format(it) }}",
                    )
                }
                onSent(answerId, code)
            }.onFailure { error ->
                log("ANSWERCOMM: tx $since [$tag] mode=${mode.code} 异常 ${error.javaClass.simpleName}: ${error.message}")
                onSent(answerId, null)
            }
        val extra = afterFirstSend
        if (extra != null && !afterFirstDone) {
            afterFirstDone = true
            runCatching { extra() }.onFailure { log("ANSWERCOMM: 诊断异常 ${it.message}") }
        }
    }
}

/**
 * 实验 B 应答线程（每个 AirPlayLink 一个，跨重连复用）。**不随 close() 关闭**：runFlow 每轮
 * connect 前都 close()，关掉会让之后所有会话的应答被丢弃（2026-12-02 审查）。单线程 core=0，
 * 空闲后线程自退（无泄漏）。会话有效性由 send 侧在链锁内判定（sendControlIfAlive）；
 * 「每会话每 msgId 至多一次」由每会话新建的 [AnswerCommResponder] 保证。
 */
class AnswerCommWorker(
    private val log: (String) -> Unit,
    keepAliveMs: Long = ControlFlushExecutors.DEFAULT_KEEP_ALIVE_MS,
) {
    private val pool = ControlFlushExecutors.create(THREAD_NAME, keepAliveMs)

    /** 投递口：执行器拒绝（理论上不会——从不 shutdown）只记日志，不抛回 Rust 回调线程。 */
    val executor: Executor =
        Executor { task ->
            try {
                pool.execute(task)
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                log("ANSWERCOMM: 执行器拒绝，丢弃")
            }
        }

    fun poolSize(): Int = pool.poolSize

    companion object {
        const val THREAD_NAME = "answer-comm"
    }
}
