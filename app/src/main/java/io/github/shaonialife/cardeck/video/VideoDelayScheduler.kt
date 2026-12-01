package io.github.shaonialife.cardeck.video

/**
 * 视频唇同步延迟调度器（纯逻辑，时钟由调用方注入，单线程使用——VideoSender 的 drain 线程）。
 *
 * 背景：音频经 SUBMIX/Policy-LOOPBACK 采集 → AAC → RTP（固定前导 lead）→ 车机音频缓冲，
 * 这段链路 Android 看不见（Submix HAL 把读管道算作「已播放」），播放器据此出画面，
 * 车机上画面就早于声音。本类把已编码帧按 X µs 延后送出，**同时 PTS + X**：
 *  - 车机按 PTS 排期 → 显示时刻 t+X+L（未加 PTS 时延后到的帧会被判「迟到」）；
 *  - 车机按到达即显示 → 显示时刻 t+X。
 * 两种模型下都正确。
 *
 * 过渡不冻结/不跳帧：延迟按墙钟以有限速率爬升/回落（[rampUpRate]/[rampDownRate] =
 * 每 1 µs 墙钟改变多少 µs 延迟）。0→300 ms @0.1 ≈ 3 s，期间帧间隔拉长 10%（肉眼难辨）；
 * 300→0 ms @0.25 ≈ 1.2 s，排队帧以 1.25 倍速追平。因速率 < 1，到期时刻与 PTS
 * 天然单调，不需要丢帧（P 帧依赖参考帧，丢帧会花屏）。
 *
 * 上限：超出 [maxFrames]/[maxBytes] 时最老的帧被**提前放行**（forced，不丢弃）。
 */
internal class VideoDelayScheduler<T>(
    private val rampUpRate: Double = DEFAULT_RAMP_UP_RATE,
    private val rampDownRate: Double = DEFAULT_RAMP_DOWN_RATE,
    private val maxFrames: Int = DEFAULT_MAX_FRAMES,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    /** 固定 PTS 偏移（debug：`video_pts_offset_ms`，只改时间戳、不缓冲）。 */
    private val ptsOffsetUs: Long = 0L,
) {
    data class Scheduled<T>(
        val item: T,
        val ptsUs: Long,
        /** true = 因缓冲上限被提前放行。 */
        val forced: Boolean,
    )

    private class Entry<T>(
        val item: T,
        val size: Int,
        val dueUs: Long,
        val ptsUs: Long,
        var forced: Boolean = false,
    )

    private val queue = ArrayDeque<Entry<T>>()
    private var current = 0.0
    private var target = 0L
    private var lastAdvanceUs = Long.MIN_VALUE
    private var ramping = false
    private var rampCompleted = false
    private var lastDueUs = Long.MIN_VALUE
    private var lastPtsUs = Long.MIN_VALUE
    private var bytes = 0L
    private var forcedPending = 0
    private var forcedPendingBytes = 0L

    val currentDelayUs: Long get() = current.toLong()
    val targetDelayUs: Long get() = target
    val queuedFrames: Int get() = queue.size
    val queuedBytes: Long get() = bytes

    /** 累计因上限提前放行的帧数。 */
    var forcedReleases = 0L
        private set

    /** 设定目标延迟（µs，钳到 0..[MAX_DELAY_US]），从当前值开始斜坡。 */
    fun setTarget(
        delayUs: Long,
        nowUs: Long,
    ) {
        advanceTo(nowUs)
        val clamped = delayUs.coerceIn(0L, MAX_DELAY_US)
        if (clamped == target) return
        target = clamped
        ramping = currentDelayUs != target
        if (!ramping) current = target.toDouble()
        rampCompleted = false
    }

    /** 按墙钟推进斜坡。 */
    fun advanceTo(nowUs: Long) {
        if (lastAdvanceUs == Long.MIN_VALUE) {
            lastAdvanceUs = nowUs
            return
        }
        val dt = (nowUs - lastAdvanceUs).coerceAtLeast(0L)
        lastAdvanceUs = maxOf(lastAdvanceUs, nowUs)
        if (dt == 0L || current == target.toDouble()) return
        val t = target.toDouble()
        current =
            if (current < t) {
                minOf(t, current + dt * rampUpRate)
            } else {
                maxOf(t, current - dt * rampDownRate)
            }
        if (current == t && ramping) {
            ramping = false
            rampCompleted = true
        }
    }

    /** 斜坡结束事件（只报一次，供日志）。 */
    fun consumeRampCompleted(): Boolean {
        val done = rampCompleted
        rampCompleted = false
        return done
    }

    /** 收入一帧（[ptsUs] = 编码器 presentationTimeUs，[nowUs] = 收到时刻）。 */
    fun offer(
        item: T,
        sizeBytes: Int,
        ptsUs: Long,
        nowUs: Long,
    ) {
        advanceTo(nowUs)
        val delay = currentDelayUs
        // 到期时刻与 PTS 单调（斜坡速率 < 1 时本就单调；这里兜住编码器 PTS 回跳/重复）
        val due = maxOf(nowUs + delay, lastDueUs)
        val rawPts = ptsUs + delay + ptsOffsetUs
        val pts = if (lastPtsUs == Long.MIN_VALUE) rawPts else maxOf(rawPts, lastPtsUs + 1)
        lastDueUs = due
        lastPtsUs = pts
        queue.addLast(Entry(item, sizeBytes, due, pts))
        bytes += sizeBytes
        enforceCaps()
    }

    private fun enforceCaps() {
        for (entry in queue) {
            val frames = queue.size - forcedPending
            val pendingBytes = bytes - forcedPendingBytes
            if (frames <= maxFrames && pendingBytes <= maxBytes) return
            if (entry.forced) continue
            entry.forced = true
            forcedPending++
            forcedPendingBytes += entry.size
        }
    }

    /** 取出所有到期（或被提前放行）的帧，按收入顺序。 */
    fun pollDue(nowUs: Long): List<Scheduled<T>> {
        advanceTo(nowUs)
        if (queue.isEmpty()) return emptyList()
        val out = ArrayList<Scheduled<T>>(2)
        while (true) {
            val head = queue.firstOrNull() ?: break
            if (!head.forced && head.dueUs > nowUs) break
            out += release(queue.removeFirst())
        }
        return out
    }

    /** 立即按序取出全部排队帧（VideoConfig 到来前/收摊时用，保持 帧→config 顺序）。 */
    fun drainAll(): List<Scheduled<T>> {
        val out = ArrayList<Scheduled<T>>(queue.size)
        while (queue.isNotEmpty()) out += release(queue.removeFirst())
        return out
    }

    private fun release(entry: Entry<T>): Scheduled<T> {
        bytes -= entry.size
        if (entry.forced) {
            forcedPending--
            forcedPendingBytes -= entry.size
            forcedReleases++
        }
        return Scheduled(entry.item, entry.ptsUs, entry.forced)
    }

    /** 距下一帧到期还有多少 µs（null = 队列空；0 = 已到期）。 */
    fun nextDueInUs(nowUs: Long): Long? {
        val head = queue.firstOrNull() ?: return null
        if (head.forced) return 0L
        return (head.dueUs - nowUs).coerceAtLeast(0L)
    }

    /** 丢弃全部排队帧并归零延迟（收摊用）。返回丢弃帧数。 */
    fun clear(): Int {
        val n = queue.size
        queue.clear()
        bytes = 0
        forcedPending = 0
        forcedPendingBytes = 0
        current = 0.0
        target = 0
        ramping = false
        rampCompleted = false
        lastDueUs = Long.MIN_VALUE
        return n
    }

    companion object {
        /** 延迟上限 1 s（设置项 0–600 ms；debug prop 最高 1000 ms 供标定）。 */
        const val MAX_DELAY_US = 1_000_000L
        const val DEFAULT_RAMP_UP_RATE = 0.1
        const val DEFAULT_RAMP_DOWN_RATE = 0.25

        /** 1 s × 60 fps 再留一倍余量。 */
        const val DEFAULT_MAX_FRAMES = 120

        /** 15 Mbps 上限下 1 s ≈ 2 MB；16 MB 给关键帧/突发留足余量。 */
        const val DEFAULT_MAX_BYTES = 16L * 1024 * 1024
    }
}
