package io.github.shaonialife.cardeck.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fake monotonic time; no AudioRecord, codec, sockets or JNI. */
class AudioPacerCalibrationTest {
    private val nominal = 23_219_954L
    private val second = 1_000_000_000L

    @Test
    fun validContentRetainsMeasuredRateAndThreePercentClamp() {
        val clock = Fixture()
        assertEquals(23_255_813L, clock.advance(10 * second, 430))
        assertEquals(22_523_355L, clock.advance(10 * second, 1000))
        assertEquals(23_916_552L, clock.advance(10 * second, 1))
    }

    @Test
    fun validContentRetainsQueueDepthCorrection() {
        val clock = Fixture()
        assertEquals(22_558_138L, clock.advance(10 * second, 430, depth = 3))
    }

    @Test
    fun skippedEncodingImmediatelyResetsAnAlreadySlowTickEvenWithoutNewFrames() {
        val clock = Fixture()
        assertEquals(23_916_552L, clock.advance(10 * second, 1))
        clock.calibration.invalidateWindow()
        assertEquals(nominal, clock.advance(1, 0))
        assertEquals(nominal, clock.advance(10 * second, 0))
    }

    @Test
    fun replacementSilenceResetsTickBeforeAnotherCalibrationWindowElapses() {
        val clock = Fixture()
        clock.advance(10 * second, 1)
        clock.calibration.onPacketDequeued(false)
        assertEquals(23_916_552L, clock.advance(nominal, 0))
        clock.calibration.onPacketDequeued(false)
        assertEquals(nominal, clock.advance(nominal, 0))
    }

    @Test
    fun resumptionStartsAFreshWindowRatherThanMeasuringSparseClicks() {
        val clock = Fixture()
        clock.advance(9 * second, 4)
        clock.calibration.invalidateWindow()
        assertEquals(nominal, clock.advance(1, 0))
        assertEquals(nominal, clock.advance(second, 43))
        assertEquals(23_255_813L, clock.advance(9 * second, 387))
    }

    @Test
    fun rapidZeroReadsAndOccasionalClicksCannotCalibrateThePacer() {
        val clock = Fixture()
        repeat(30_000) { index ->
            // Many skipped zero reads per tick; counter is encoded frames, not reads.
            repeat(8) { clock.calibration.invalidateWindow() }
            assertEquals(nominal, clock.advance(10_000_000, if (index % 1000 == 0) 1 else 0))
        }
    }

    @Test
    fun fiveMinutesSilenceThenFiveMinutesContentDoesNotBuildASlowPacerQueue() {
        val clock = Fixture()
        var sentSamples = 0L
        var nextSend = clock.now
        // Synthetic silence advances RTP at nominal rate, despite sparse encoder output.
        while (clock.now < 1 + 300 * second) {
            clock.calibration.invalidateWindow()
            clock.advance(nominal, if (sentSamples % 100 == 0L) 1 else 0)
            while (nextSend <= clock.now) {
                sentSamples += 1024
                nextSend += clock.calibration.tickNanos
            }
        }
        assertTrue("Five minutes must not lose seconds of RTP time", sentSamples in 13_228_000L..13_232_000L)
        println("Five-minute silence: samples=$sentSamples")
        clock.calibration.invalidateWindow() // content resumes: discard the mixed window
        clock.advance(1, 0)
        var queue = 0
        var dropped = 0
        var maxQueue = 0
        var nextCapture = clock.now
        val end = clock.now + 300 * second
        while (clock.now < end) {
            clock.advance(1_000_000, 0, queue)
            // 1024 / 44100 seconds, independently specified input cadence.
            while (nextCapture <= clock.now) {
                if (queue == 16) {
                    dropped++
                } else {
                    queue++
                }
                clock.fed++
                nextCapture += 23_219_954
            }
            while (nextSend <= clock.now) {
                clock.calibration.onPacketDequeued(queue > 0)
                clock.calibration.resetInvalidWindow(clock.now, clock.fed)
                if (queue > 0) queue--
                nextSend += clock.calibration.tickNanos
            }
            maxQueue = maxOf(maxQueue, queue)
        }
        assertEquals("No content should be discarded after silence", 0, dropped)
        assertTrue("No inherited slow-tick backlog: max=$maxQueue", maxQueue <= 3)
        println("Five-minute resumed content: maxQueue=$maxQueue dropped=$dropped tick=${clock.calibration.tickNanos}")
    }

    @Test
    fun fiveMinutesSlowerNonzeroCaptureLearnsItsRateDespiteIsolatedUnderflows() {
        val run = simulateContent(23_454_499L)
        println("Five-minute nonzero capture -1%: $run")
        assertTrue("The slower content clock must be learned: $run", run.tick in 23_300_000L..23_600_000L)
        assertEquals("No queue overflow: $run", 0, run.dropped)
        assertTrue("Isolated underflows must not recur all five minutes: $run", run.replacements <= 20)
        assertTrue("Queue remains bounded: $run", run.maxQueue <= 4)
    }

    @Test
    fun fiveMinutesFasterNonzeroCaptureLearnsItsRateWithoutQueueOverflow() {
        val run = simulateContent(22_990_053L)
        println("Five-minute nonzero capture +1%: $run")
        // Existing queue-depth correction can reach the -3% tick clamp.
        assertTrue("The faster content clock must be learned: $run", run.tick in 22_523_355L..23_200_000L)
        assertEquals("No queue overflow: $run", 0, run.dropped)
        assertTrue("No sustained synthetic silence: $run", run.replacements <= 20)
        assertTrue("Queue remains bounded: $run", run.maxQueue <= 8)
    }

    @Test
    fun aSingleUnderflowDoesNotThrowAwayAnOtherwiseValidContentWindow() {
        val clock = Fixture()
        clock.advance(9 * second, 380)
        clock.calibration.onPacketDequeued(false)
        clock.calibration.resetInvalidWindow(clock.now, clock.fed)
        assertEquals(23_255_813L, clock.advance(second, 50))
    }

    @Test
    fun sustainedReplacementWithoutCaptureSkipsRestoresNominalInsteadOfMeasuringStarvation() {
        val clock = Fixture()
        assertEquals(23_916_552L, clock.advance(10 * second, 1))
        repeat(1000) {
            clock.calibration.onPacketDequeued(false)
            clock.advance(nominal, 0)
        }
        assertEquals(nominal, clock.calibration.tickNanos)
    }

    private data class ContentRun(
        val tick: Long,
        val replacements: Int,
        val maxQueue: Int,
        val dropped: Int,
    )

    private fun simulateContent(captureInterval: Long): ContentRun {
        val clock = Fixture()
        var queue = 2
        var maxQueue = queue
        var dropped = 0
        var replacements = 0
        var nextCapture = clock.now + captureInterval
        var nextSend = clock.now + nominal
        val end = clock.now + 300 * second
        while (clock.now < end) {
            clock.now += 1_000_000
            while (nextCapture <= clock.now) {
                if (queue == 16) dropped++ else queue++
                clock.fed++
                nextCapture += captureInterval
            }
            var tick = clock.calibration.resetInvalidWindow(clock.now, clock.fed)
            maxQueue = maxOf(maxQueue, queue)
            if (clock.now < nextSend) continue
            while (nextSend <= clock.now) {
                clock.calibration.onPacketDequeued(queue > 0)
                if (queue > 0) queue-- else replacements++
                tick = clock.calibration.resetInvalidWindow(clock.now, clock.fed)
                nextSend += tick
            }
            // Same depth-drain rule as AudioSender: extra sends occupy future ticks.
            var drained = 0
            while (queue > 2 && drained < 2) {
                clock.calibration.onPacketDequeued(true)
                queue--
                nextSend += tick
                drained++
            }
            clock.calibration.update(clock.now, clock.fed, queue)
            maxQueue = maxOf(maxQueue, queue)
        }
        return ContentRun(clock.calibration.tickNanos, replacements, maxQueue, dropped)
    }

    @Test
    fun explicitPauseModeKeepsItsExistingCalibrationBehavior() {
        val clock = Fixture(pauseThrottle = true)
        assertEquals(23_916_552L, clock.advance(10 * second, 1))
        clock.calibration.invalidateWindow()
        assertEquals(23_916_552L, clock.advance(10 * second, 0))
        assertEquals(23_255_813L, clock.advance(10 * second, 430))
    }

    private inner class Fixture(
        pauseThrottle: Boolean = false,
    ) {
        var now = 1L
        var fed = 0L
        val calibration = AudioPacerCalibration(nominal, pauseThrottle)

        init {
            calibration.start(now, fed)
        }

        fun advance(
            nanos: Long,
            frames: Long,
            depth: Int = 0,
        ): Long {
            now += nanos
            fed += frames
            return calibration.update(now, fed, depth)
        }
    }
}
