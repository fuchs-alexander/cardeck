package io.github.shaonialife.cardeck.audio.voicemic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class VoiceMicOwnershipTest {
    @Test fun finishedAttemptCannotBeOverwrittenBeforeItsFallback() {
        val scope = VoiceMicOwnership(7)
        assertTrue(scope.start(7, 1))
        scope.requestAttempted(7, 1)
        assertTrue(scope.finish(7, 1))
        // Deterministic I1 interleaving: the new request lands exactly between
        // the old worker's finish and fallback, without sleeps or mocked state.
        val newerStarted = scope.start(7, 2)
        var oldCloses = 0
        assertTrue(
            scope.fallback(7, 1) {
                oldCloses++
                true
            },
        )
        assertFalse(newerStarted)
        assertEquals(1, oldCloses)
        assertFalse(scope.start(7, 2))
        assertFalse(scope.fallback(7, 1) { error("duplicate old cleanup") })
    }

    @Test fun lateEndedCleanupCannotFinishTheNewerUnsentSpeechOwner() {
        val scope = VoiceMicOwnership(7)
        assertTrue(scope.start(7, 1))
        assertTrue(scope.finish(7, 1)) // No request: a fresh speech is allowed.
        assertTrue(scope.start(7, 2))
        assertFalse(scope.finish(7, 1)) // Delayed worker1 ended callback.
        assertFalse(scope.start(7, 3))
        scope.requestAttempted(7, 2)
        assertTrue(scope.fallback(7, 2) { true })
    }

    @Test fun competingFallbacksConsumeOnceBeforeRecursiveHostCallbackOutsideMonitor() {
        val scope = VoiceMicOwnership(7)
        scope.start(7, 1)
        scope.requestAttempted(7, 1)
        scope.finish(7, 1)
        assertFalse(scope.fallback(8, 1) { error("new session must not close") })
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val done = CountDownLatch(2)
        val failures = ConcurrentLinkedQueue<Throwable>()
        val closes = AtomicInteger()
        val accepted = AtomicInteger()
        repeat(2) {
            Thread {
                try {
                    ready.countDown()
                    assertTrue(go.await(3, TimeUnit.SECONDS))
                    if (scope.fallback(7, 1) {
                            assertFalse("host callback must not hold the lease monitor", Thread.holdsLock(scope))
                            closes.incrementAndGet()
                            assertFalse(scope.fallback(7, 1) { error("recursive cleanup") })
                            true
                        }
                    ) {
                        accepted.incrementAndGet()
                    }
                } catch (error: Throwable) {
                    failures.add(error)
                } finally {
                    done.countDown()
                }
            }.apply {
                isDaemon = true
                start()
            }
        }
        assertTrue(ready.await(3, TimeUnit.SECONDS))
        go.countDown()
        assertTrue(done.await(3, TimeUnit.SECONDS))
        failures.firstOrNull()?.let { throw AssertionError("concurrent fallback failed", it) }
        assertEquals(1, closes.get())
        assertEquals(1, accepted.get())
        scope.retire()
        assertFalse(scope.fallback(7, 1) { error("retired session") })
        assertFalse(scope.start(8, 2))
    }

    @Test fun gateIsExactAndReleaseNeverReadsProperty() {
        var reads = 0
        assertFalse(
            VoiceMicOwnership.enabled(false) {
                reads++
                "1"
            },
        )
        assertEquals(0, reads)
        for (value in listOf("", "true", "01", " 1", "1 ")) {
            assertFalse(VoiceMicOwnership.enabled(true) { value })
        }
        assertTrue(VoiceMicOwnership.enabled(true) { "1" })
    }

    @Test fun ownVoiceWithoutMusicCanStartOnlyOncePerSpeech() {
        val scope = VoiceMicOwnership(7)
        assertFalse(scope.start(6, 1))
        assertTrue(scope.start(7, 1))
        assertFalse(scope.start(7, 1))
        assertFalse(scope.finish(7, 2))
        assertTrue(scope.finish(7, 1))
        assertFalse(scope.start(7, 1))
        assertTrue(scope.start(7, 2))
    }

    @Test fun fallbackRightIsConsumedBeforeCallbackAndNeverReset() {
        val scope = VoiceMicOwnership(7)
        assertTrue(scope.start(7, 1))
        scope.requestAttempted(7, 1)
        var calls = 0
        assertTrue(
            scope.fallback(7, 1) {
                calls++
                assertFalse(scope.fallback(7, 1) { error("recursive fallback") })
                true
            },
        )
        assertFalse(scope.fallback(7, 1) { error("second fallback") })
        scope.retire()
        assertFalse(scope.start(7, 2))
        assertEquals(1, calls)
    }

    @Test fun staleSessionAndUnsentProbeCannotCloseAnything() {
        val scope = VoiceMicOwnership(7)
        scope.start(7, 1)
        assertFalse(scope.fallback(7, 1) { error("unsent") })
        scope.requestAttempted(7, 1)
        assertFalse(scope.fallback(8, 1) { error("new session") })
        scope.retire()
        assertFalse(scope.fallback(7, 1) { error("retired") })
    }
}
