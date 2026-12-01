package io.github.shaonialife.cardeck.video

/**
 * 唇同步胶水层：节流地（默认每 1 s）读取设置/debug prop/前台应用/媒体会话，
 * 经 [VideoLipSyncPolicy] 得出目标延迟；决策变化时打一行日志。
 * 由 VideoSender 的 drain 线程调用（单线程）；输入都是廉价的 volatile 读 / 内存 prefs。
 */
class VideoLipSyncController(
    private val settingMs: () -> Int,
    private val foregroundPkg: () -> String?,
    private val playingLocalPkgs: () -> Collection<String>,
    private val audioToCar: () -> Boolean,
    private val debugProps: () -> VideoLipSyncDebugProps = VideoLipSyncDebugProps::read,
    private val log: (String) -> Unit,
    private val evalIntervalMs: Long = 1_000L,
) {
    private var lastEvalMs = Long.MIN_VALUE
    private var decision = VideoLipSyncPolicy.Decision(0, VideoLipSyncPolicy.Reason.NONE, null)
    private var source = VideoLipSyncPolicy.Source.SETTING

    val currentDecision: VideoLipSyncPolicy.Decision get() = decision
    val currentSource: VideoLipSyncPolicy.Source get() = source

    /** 当前目标延迟（µs）。 */
    fun targetDelayUs(nowMs: Long): Long {
        if (lastEvalMs == Long.MIN_VALUE || nowMs - lastEvalMs >= evalIntervalMs) {
            lastEvalMs = nowMs
            evaluate()
        }
        return decision.targetMs * 1_000L
    }

    private fun evaluate() {
        val (configured, src) =
            VideoLipSyncPolicy.resolveConfigured(
                runCatching(settingMs).getOrDefault(VideoLipSyncPolicy.DEFAULT_MS),
                runCatching(debugProps).getOrNull()?.delayOverrideMs,
            )
        val next =
            VideoLipSyncPolicy.decide(
                runCatching(foregroundPkg).getOrNull(),
                runCatching(playingLocalPkgs).getOrDefault(emptyList()),
                runCatching(audioToCar).getOrDefault(false),
                configured,
            )
        val changed = next != decision || (next.targetMs > 0 && src != source)
        val wasActive = decision.targetMs > 0
        decision = next
        source = src
        if (!changed) return
        val srcText = if (src == VideoLipSyncPolicy.Source.DEBUG_PROP) "debug.cardeck.video_delay_ms" else "设置项"
        if (next.targetMs > 0) {
            val why = if (next.reason == VideoLipSyncPolicy.Reason.FOREGROUND) "前台" else "媒体会话播放中"
            log("VIDEO: 唇同步延迟启用 → ${next.targetMs}ms（$why ${next.pkg}；来源=$srcText；斜坡过渡）")
        } else if (wasActive) {
            log("VIDEO: 唇同步延迟停用 → 0ms（原因=${next.reason}；斜坡回落）")
        }
    }
}
