package io.github.shaonialife.cardeck.audio

import java.util.concurrent.atomic.AtomicBoolean

/** Encoder-output rate calibration, owned by the audio pacer. */
internal class AudioPacerCalibration(
    private val nominalTickNanos: Long,
    private val pauseThrottleEnabled: Boolean,
) {
    var tickNanos: Long = nominalTickNanos
        private set

    private var startNanos = 0L
    private var startFedFrames = 0L
    private val invalidWindow = AtomicBoolean(false)
    private var previousPacketWasReplacement = false

    fun start(
        nowNanos: Long,
        fedFrames: Long,
    ) {
        startNanos = nowNanos
        startFedFrames = fedFrames
    }

    fun invalidateWindow() {
        // Capture and pacer can both report gaps; preserve events across threads.
        // Explicit pause throttling keeps its previous calibration semantics.
        if (!pauseThrottleEnabled) invalidWindow.set(true)
    }

    fun onPacketDequeued(hasContent: Boolean) {
        // A slightly slower capture clock causes isolated empty polls. Keep that
        // valid rate window; consecutive replacements instead indicate starvation.
        if (!hasContent && previousPacketWasReplacement) invalidateWindow()
        previousPacketWasReplacement = !hasContent
    }

    /** Consume gaps before sleeping/sending, not just at the next ten-second boundary. */
    fun resetInvalidWindow(
        nowNanos: Long,
        fedFrames: Long,
    ): Long {
        if (invalidWindow.getAndSet(false)) {
            tickNanos = nominalTickNanos
            start(nowNanos, fedFrames)
        }
        return tickNanos
    }

    fun update(
        nowNanos: Long,
        fedFrames: Long,
        queueDepth: Int,
    ): Long {
        resetInvalidWindow(nowNanos, fedFrames)
        if (startNanos > 0 && nowNanos - startNanos >= AudioSender.TICK_CALIB_WINDOW_NANOS) {
            val fedInWindow = fedFrames - startFedFrames
            if (fedInWindow > 0 && nowNanos > startNanos) {
                var targetTick = (nowNanos - startNanos) / fedInWindow
                val depth = queueDepth - AudioSender.QUEUE_TARGET
                if (depth > 0) {
                    val shrinkPercent = (depth * 3L).coerceAtMost(AudioSender.TICK_ADJUST_PERCENT_MAX)
                    targetTick = targetTick * (100 - shrinkPercent) / 100
                }
                val lo = nominalTickNanos * (100 - AudioSender.TICK_ADJUST_PERCENT_MAX) / 100
                val hi = nominalTickNanos * (100 + AudioSender.TICK_ADJUST_PERCENT_MAX) / 100
                tickNanos = targetTick.coerceIn(lo, hi)
            }
            start(nowNanos, fedFrames)
        }
        return tickNanos
    }
}
