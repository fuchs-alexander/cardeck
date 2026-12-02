package io.github.shaonialife.cardeck.bt

/**
 * 「下车自动结束」判定（车机蓝牙 ACL_DISCONNECTED → AUTO_STOP_SESSION）。
 *
 * ACL 断开只有在本轮连接**确实建立过 CarPlay 会话**（AirPlay 连接序完成、视频
 * 发送端已装配）后才代表「人下车了」。在此之前的 ACL 断开多半是我们自己的
 * RFCOMM 尝试失败、车机拆链（或 HFP 被断开）引起的抖动——此前直接收摊，手动
 * 启动、从未连上的会话 ~1s 内被「下车自动结束」掐掉，重试循环根本跑不起来
 * （2026-11-28 BMW G11 / NBT EVO 实测：每次 RFCOMM 失败都跟一次 ACL 断开）。
 *
 * 世代语义：[onConnectionStarted]（每次「启动连接」）清零，[onCarPlayEstablished]
 * 置位。纯 Kotlin，无 Android 依赖，便于单测。
 */
object AutoStopPolicy {
    enum class Decision {
        /** 会话在跑且本轮已建立过 CarPlay：真下车，结束会话。 */
        STOP_SESSION,

        /** 会话在跑但本轮从未建立 CarPlay：ACL 抖动，忽略（保持重试）。 */
        IGNORE_NOT_ESTABLISHED,

        /** 没有会话：只收起被 startService 拉起的空服务。 */
        STOP_IDLE_SERVICE,

        /** 推流仍在进行：ACL 断开不是下车（BMW 无线 CarPlay 期间会主动断 BT，2026-11-29 实测）。 */
        IGNORE_STREAMING,

        /**
         * 本轮已建立过 CarPlay、车机侧断开后虚拟屏处于保留态：交由保留期处理（3 个重试窗口，
         * 结束时按「上车自动连接」收起会话与服务）——ACL 断开/宽限期不得抢先收摊，否则
         * 下一轮要重新入网（2026-12-02 BMW G11：HU 推流前 ~1s 断 ACL、~10s 后 EOF，
         * 宽限期在保留态里到点把会话+服务整个收掉，下一轮多花 ~3.5s）。
         */
        IGNORE_RETENTION,
    }

    /** 宽限期到点的结论（日志区分用；只有 [STOP_SESSION] 才收摊）。 */
    enum class GraceOutcome {
        STOP_SESSION,

        /** 宽限期内目标车机 ACL 重连 / 新一轮连接：抖动，保持会话。 */
        ACL_RECONNECTED,

        /** 推流仍在进行。 */
        IGNORE_STREAMING,

        /** 保留态：交由保留期处理。 */
        IGNORE_RETENTION,

        /** 其它（会话已不在 / 本轮未建立）：不再满足收摊条件。 */
        NO_LONGER_STOP,
    }

    @Volatile
    private var establishedThisRound = false

    /**
     * ACL 世代：每次目标车机 ACL 连入、每轮新连接都 +1。下车判定的宽限期开始时取一个
     * 令牌，宽限期结束时世代未变才真正收摊（宽限期内重新连入 = HFP/ACL 抖动，不是下车）。
     */
    @Volatile
    private var aclGeneration = 0L

    /** 新一轮「启动连接」（手动或上车自动）：尚未建立 CarPlay。 */
    fun onConnectionStarted() {
        establishedThisRound = false
        aclGeneration++
    }

    /** 目标车机 ACL 连入（CarBluetoothReceiver）：作废进行中的下车宽限期。 */
    fun onAclConnected() {
        aclGeneration++
    }

    /** STOP_SESSION 判定后开始宽限期，返回令牌（[STOP_GRACE_MS] 后交给 [shouldStopAfterGrace]）。 */
    fun beginStopGrace(): Long = aclGeneration

    /** 宽限期结束：期间无 ACL 重连 / 无新一轮连接，且仍满足 STOP_SESSION 才收摊。 */
    fun shouldStopAfterGrace(
        token: Long,
        sessionRunning: Boolean,
        streaming: Boolean = false,
        retentionActive: Boolean = false,
    ): Boolean = afterGrace(token, sessionRunning, streaming, retentionActive) == GraceOutcome.STOP_SESSION

    /** 宽限期到点的完整结论（[shouldStopAfterGrace] 的带原因版本）。 */
    fun afterGrace(
        token: Long,
        sessionRunning: Boolean,
        streaming: Boolean = false,
        retentionActive: Boolean = false,
    ): GraceOutcome {
        if (token != aclGeneration) return GraceOutcome.ACL_RECONNECTED
        return when (decide(sessionRunning, streaming, retentionActive)) {
            Decision.STOP_SESSION -> GraceOutcome.STOP_SESSION
            Decision.IGNORE_STREAMING -> GraceOutcome.IGNORE_STREAMING
            Decision.IGNORE_RETENTION -> GraceOutcome.IGNORE_RETENTION
            Decision.IGNORE_NOT_ESTABLISHED, Decision.STOP_IDLE_SERVICE -> GraceOutcome.NO_LONGER_STOP
        }
    }

    /** 下车宽限期（kopfloser Betrieb：短暂 ACL/HFP 抖动不应结束会话）。 */
    const val STOP_GRACE_MS = 10_000L

    /**
     * 宽限期判定「收摊」后的复核间隔：VideoSender 停止（推流=false）到 onEnded 进入保留态
     * 之间有几十毫秒空窗，而 BMW 的 HU 看门狗 EOF 恰好与宽限期几乎同时到点（2026-12-02）。
     */
    const val STOP_SETTLE_MS = 2_000L

    /** AirPlay 连接序完成、视频推流已装配：此后 ACL 断开按「下车」处理。 */
    fun onCarPlayEstablished() {
        establishedThisRound = true
    }

    val isEstablished: Boolean get() = establishedThisRound

    fun decide(
        sessionRunning: Boolean,
        streaming: Boolean = false,
        retentionActive: Boolean = false,
    ): Decision = decide(sessionRunning, establishedThisRound, streaming, retentionActive)

    fun decide(
        sessionRunning: Boolean,
        establishedThisRound: Boolean,
        streaming: Boolean = false,
        retentionActive: Boolean = false,
    ): Decision =
        when {
            !sessionRunning -> Decision.STOP_IDLE_SERVICE
            streaming -> Decision.IGNORE_STREAMING
            // 保留态只会在建立过 CarPlay 之后进入（屏在 + 车机侧断开）；放在 established
            // 之前判定，保留期回连轮（尚未重新建立）同样交由保留期处理
            retentionActive -> Decision.IGNORE_RETENTION
            establishedThisRound -> Decision.STOP_SESSION
            else -> Decision.IGNORE_NOT_ESTABLISHED
        }
}
