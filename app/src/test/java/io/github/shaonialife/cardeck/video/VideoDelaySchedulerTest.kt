package io.github.shaonialife.cardeck.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDelaySchedulerTest {
    private fun scheduler(
        maxFrames: Int = 120,
        maxBytes: Long = 64L * 1024 * 1024,
    ) = VideoDelayScheduler<Int>(
        rampUpRate = 0.1,
        rampDownRate = 0.25,
        maxFrames = maxFrames,
        maxBytes = maxBytes,
    )

    @Test
    fun zeroDelayIsPassThrough() {
        val s = scheduler()
        s.offer(1, 100, ptsUs = 5_000, nowUs = 1_000_000)
        val out = s.pollDue(1_000_000)
        assertEquals(listOf(1), out.map { it.item })
        assertEquals(5_000, out.single().ptsUs)
        assertEquals(0, s.queuedFrames)
        assertNull(s.nextDueInUs(1_000_000))
    }

    @Test
    fun rampUpIsGradualNotAHardStop() {
        val s = scheduler()
        var now = 0L
        s.setTarget(300_000, now)
        // 30 fps：每 33 333 µs 一帧；一帧最多多等 rampUpRate × 帧间隔 ≈ 3.3 ms
        var lastOutAt = 0L
        var maxGap = 0L
        var lastPts = Long.MIN_VALUE
        repeat(300) { i ->
            s.offer(i, 1000, ptsUs = now, nowUs = now)
            // 1 ms 粒度轮询
            for (t in now until now + 33_333 step 1_000) {
                s.pollDue(t).forEach {
                    assertTrue("PTS monoton", it.ptsUs > lastPts)
                    lastPts = it.ptsUs
                    if (lastOutAt > 0) maxGap = maxOf(maxGap, t - lastOutAt)
                    lastOutAt = t
                }
            }
            now += 33_333
        }
        // 无 300 ms 硬停顿：最大发送间隔只比帧间隔略长
        assertTrue("maxGap=$maxGap", maxGap <= 33_333 + 5_000)
        // 约 3 s 后达到目标
        assertEquals(300_000, s.currentDelayUs)
    }

    @Test
    fun steadyStateDelaysFramesAndShiftsPtsByTheSameAmount() {
        val s = scheduler()
        s.setTarget(300_000, 0)
        s.advanceTo(10_000_000) // 斜坡早已结束
        assertEquals(300_000, s.currentDelayUs)
        s.offer(7, 100, ptsUs = 10_000_000, nowUs = 10_000_000)
        assertTrue(s.pollDue(10_299_999).isEmpty())
        assertEquals(1L, s.nextDueInUs(10_299_999))
        val out = s.pollDue(10_300_000).single()
        assertEquals(7, out.item)
        assertEquals(10_300_000, out.ptsUs)
        assertFalse(out.forced)
    }

    @Test
    fun rampDownFlushesQueueFasterWithoutDroppingOrReordering() {
        val s = scheduler()
        s.setTarget(300_000, 0)
        s.advanceTo(10_000_000)
        var now = 10_000_000L
        val sent = mutableListOf<Int>()
        var lastPts = Long.MIN_VALUE
        var lastDueCheck = 0L
        repeat(30) { i ->
            s.offer(i, 100, now, now)
            now += 33_333
        }
        s.setTarget(0, now)
        repeat(120) { i ->
            s.offer(100 + i, 100, now, now)
            for (t in now until now + 33_333 step 1_000) {
                s.pollDue(t).forEach {
                    assertTrue(it.ptsUs > lastPts)
                    lastPts = it.ptsUs
                    sent += it.item
                    lastDueCheck = t
                }
            }
            now += 33_333
        }
        // 全部帧按顺序发出，无丢弃
        assertEquals((0 until 30).toList() + (100 until 100 + 120).toList(), sent.take(150))
        assertEquals(0, s.currentDelayUs)
        assertTrue(lastDueCheck > 0)
    }

    @Test
    fun rampCompletionIsReportedOnce() {
        val s = scheduler()
        s.setTarget(100_000, 0)
        assertFalse(s.consumeRampCompleted())
        s.advanceTo(500_000)
        assertFalse(s.consumeRampCompleted())
        s.advanceTo(1_000_000)
        assertTrue(s.consumeRampCompleted())
        assertFalse(s.consumeRampCompleted())
    }

    @Test
    fun overflowReleasesOldestFramesEarlyInsteadOfDropping() {
        val s = scheduler(maxFrames = 3)
        s.setTarget(300_000, 0)
        s.advanceTo(10_000_000)
        val now = 10_000_000L
        (1..5).forEach { s.offer(it, 10, now + it, now + it) }
        val out = s.pollDue(now + 6)
        assertEquals(listOf(1, 2), out.map { it.item })
        assertTrue(out.all { it.forced })
        assertEquals(3, s.queuedFrames)
        assertEquals(2L, s.forcedReleases)
    }

    @Test
    fun byteCapAlsoForcesRelease() {
        val s = scheduler(maxBytes = 1_000)
        s.setTarget(300_000, 0)
        s.advanceTo(10_000_000)
        s.offer(1, 600, 1, 10_000_000)
        s.offer(2, 600, 2, 10_000_001)
        assertEquals(listOf(1), s.pollDue(10_000_002).map { it.item })
        assertEquals(600L, s.queuedBytes)
    }

    @Test
    fun drainAllReturnsEverythingInOrderAndEmptiesQueue() {
        val s = scheduler()
        s.setTarget(300_000, 0)
        s.advanceTo(10_000_000)
        (1..4).forEach { s.offer(it, 10, 10_000_000L + it, 10_000_000L + it) }
        assertEquals(listOf(1, 2, 3, 4), s.drainAll().map { it.item })
        assertEquals(0, s.queuedFrames)
        assertEquals(0L, s.queuedBytes)
        assertTrue(s.pollDue(20_000_000).isEmpty())
    }

    @Test
    fun clearDropsQueueAndResetsDelay() {
        val s = scheduler()
        s.setTarget(300_000, 0)
        s.advanceTo(10_000_000)
        s.offer(1, 10, 1, 10_000_000)
        assertEquals(1, s.clear())
        assertEquals(0, s.queuedFrames)
        assertEquals(0L, s.currentDelayUs)
        assertEquals(0L, s.targetDelayUs)
    }

    @Test
    fun ptsStaysMonotonicEvenIfEncoderPtsJumpsBackOrRepeats() {
        val s = scheduler()
        s.offer(1, 10, ptsUs = 1_000, nowUs = 0)
        s.offer(2, 10, ptsUs = 1_000, nowUs = 1)
        s.offer(3, 10, ptsUs = 500, nowUs = 2)
        val pts = s.pollDue(10).map { it.ptsUs }
        assertEquals(3, pts.size)
        assertTrue(pts[0] < pts[1] && pts[1] < pts[2])
    }

    @Test
    fun fixedPtsOffsetIsAddedWithoutBuffering() {
        val s = VideoDelayScheduler<Int>(ptsOffsetUs = 200_000)
        s.offer(1, 10, ptsUs = 1_000, nowUs = 0)
        val out = s.pollDue(0).single()
        assertEquals(201_000, out.ptsUs)
    }

    @Test
    fun targetIsClampedToMaximum() {
        val s = scheduler()
        s.setTarget(10_000_000, 0)
        assertEquals(VideoDelayScheduler.MAX_DELAY_US, s.targetDelayUs)
        s.setTarget(-5, 0)
        assertEquals(0L, s.targetDelayUs)
    }
}
