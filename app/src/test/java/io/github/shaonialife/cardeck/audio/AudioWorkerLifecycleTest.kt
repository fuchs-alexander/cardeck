package io.github.shaonialife.cardeck.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AudioWorkerLifecycleTest {
    private fun CountDownLatch.awaitOrFail() = assertTrue(await(5, TimeUnit.SECONDS))

    private fun awaitIgnoringInterrupts(latch: CountDownLatch) {
        while (true) {
            try {
                latch.await()
                return
            } catch (_: InterruptedException) {
            }
        }
    }

    // A timeout must never release a buffer still held by either producer.
    @Test
    fun stopUnblocksReadButDefersReleaseUntilCaptureAndPacerTerminateEvenAfterTimeout() {
        val readEntered = CountDownLatch(1)
        val readUnblocked = CountDownLatch(1)
        val captureWriting = CountDownLatch(1)
        val finishCapture = CountDownLatch(1)
        val pacerWriting = CountDownLatch(1)
        val finishPacer = CountDownLatch(1)
        val warned = CountDownLatch(1)
        val released = CountDownLatch(1)
        val order = Collections.synchronizedList(mutableListOf<String>())
        val lifecycle =
            AudioWorkerLifecycle(
                unblock = {
                    order += "unblock"
                    readUnblocked.countDown()
                },
                release = {
                    order += "release"
                    released.countDown()
                },
                log = { warned.countDown() },
                joinWarningMillis = 20,
            )
        try {
            assertTrue(
                lifecycle.start {
                    lifecycle.launch("capture") {
                        readEntered.countDown()
                        awaitIgnoringInterrupts(readUnblocked)
                        captureWriting.countDown()
                        awaitIgnoringInterrupts(finishCapture)
                        order += "capture-end"
                    }
                    lifecycle.launch("pacer") {
                        pacerWriting.countDown()
                        awaitIgnoringInterrupts(finishPacer)
                        order += "pacer-end"
                    }
                    true
                },
            )
            readEntered.awaitOrFail()
            pacerWriting.awaitOrFail()
            lifecycle.stop()
            assertFalse(lifecycle.running.get())
            captureWriting.awaitOrFail()
            warned.awaitOrFail()
            assertEquals(1L, released.count)
            finishCapture.countDown()
            // Pacer can also hold input/output buffers: capture alone is insufficient.
            assertEquals(1L, released.count)
        } finally {
            finishCapture.countDown()
            finishPacer.countDown()
            lifecycle.stop()
        }
        released.awaitOrFail()
        assertEquals("unblock", order.first())
        assertEquals("release", order.last())
        assertTrue(order.containsAll(listOf("capture-end", "pacer-end")))
    }

    // EOF/failure on a worker must not join itself, nor deadlock a concurrent binder stop.
    @Test
    fun workerEofAndConcurrentRepeatedStopsReleaseOnceAfterWorkerReturn() {
        val enter = CountDownLatch(1)
        val eof = CountDownLatch(1)
        val returned = CountDownLatch(1)
        val released = CountDownLatch(1)
        val releases = AtomicInteger()
        val unblocks = AtomicInteger()
        val lifecycle =
            AudioWorkerLifecycle(
                unblock = { unblocks.incrementAndGet() },
                release = {
                    assertEquals(0L, returned.count)
                    releases.incrementAndGet()
                    released.countDown()
                },
                log = {},
            )
        assertTrue(
            lifecycle.start {
                lifecycle.launch("capture") {
                    enter.countDown()
                    awaitIgnoringInterrupts(eof)
                    lifecycle.stop()
                    returned.countDown()
                }
                true
            },
        )
        enter.awaitOrFail()
        eof.countDown()
        val binder = Thread { repeat(20) { lifecycle.stop() } }.apply { start() }
        binder.join(5000)
        assertFalse(binder.isAlive)
        released.awaitOrFail()
        lifecycle.stop()
        assertEquals(1, releases.get())
        assertEquals(1, unblocks.get())
    }

    // Failed startup owns partial resources too, even when no worker was started.
    @Test
    fun startupFailureReleasesPartialResourcesAndCannotRestartWhileStopping() {
        val released = CountDownLatch(1)
        val order = Collections.synchronizedList(mutableListOf<String>())
        val lifecycle =
            AudioWorkerLifecycle(
                unblock = { order += "unblock" },
                release = {
                    order += "release"
                    released.countDown()
                },
                log = {},
            )
        assertFalse(
            lifecycle.start {
                order += "allocated"
                false
            },
        )
        released.awaitOrFail()
        assertEquals(listOf("allocated", "unblock", "release"), order)
        assertFalse(
            lifecycle.start {
                fail("stopped sender restarted")
                true
            },
        )
    }

    @Test
    fun thrownStartupErrorAlsoReleasesPartialResources() {
        val released = CountDownLatch(1)
        val expected = IllegalStateException("setup failed after allocation")
        val lifecycle = AudioWorkerLifecycle(unblock = {}, release = { released.countDown() }, log = {})
        try {
            lifecycle.start { throw expected }
            fail("startup error was swallowed")
        } catch (actual: IllegalStateException) {
            assertTrue(expected === actual)
        }
        released.awaitOrFail()
        assertFalse(lifecycle.running.get())
    }

    @Test
    fun externalStopWaitsForWinningWorkersHostCallbackBeforeStartingNextHelper() {
        val workerStarted = CountDownLatch(1)
        val allowStop = CountDownLatch(1)
        val beforeHostCallback = CountDownLatch(1)
        val allowHostCallback = CountDownLatch(1)
        val externalEntered = CountDownLatch(1)
        val externalReturned = CountDownLatch(1)
        val released = CountDownLatch(1)
        val helperGeneration = AtomicInteger(1)
        val helperStopped = AtomicInteger()
        val lifecycle =
            AudioWorkerLifecycle(
                unblock = {
                    beforeHostCallback.countDown()
                    awaitIgnoringInterrupts(allowHostCallback)
                    helperStopped.set(helperGeneration.get())
                },
                release = { released.countDown() },
                log = {},
            )
        assertTrue(
            lifecycle.start {
                lifecycle.launch("capture") {
                    workerStarted.countDown()
                    awaitIgnoringInterrupts(allowStop)
                    lifecycle.stop()
                }
                true
            },
        )
        workerStarted.awaitOrFail()
        allowStop.countDown()
        beforeHostCallback.awaitOrFail()
        val external =
            Thread {
                externalEntered.countDown()
                lifecycle.stop()
                helperGeneration.set(2)
                externalReturned.countDown()
            }.apply { start() }
        try {
            externalEntered.awaitOrFail()
            assertFalse("external stop returned before old host callback", externalReturned.await(200, TimeUnit.MILLISECONDS))
        } finally {
            allowHostCallback.countDown()
            external.join(5000)
        }
        externalReturned.awaitOrFail()
        released.awaitOrFail()
        assertEquals(1, helperStopped.get())
        assertEquals(2, helperGeneration.get())
    }

    @Test
    fun failedStartWaitsForParallelStopHostPhaseOutsidePublicationLock() {
        val setupEntered = CountDownLatch(1)
        val finishSetup = CountDownLatch(1)
        val hostEntered = CountDownLatch(1)
        val finishHost = CountDownLatch(1)
        val startReturned = CountDownLatch(1)
        val lifecycle =
            AudioWorkerLifecycle(
                unblock = {
                    hostEntered.countDown()
                    awaitIgnoringInterrupts(finishHost)
                },
                release = {},
                log = {},
            )
        val starter =
            Thread {
                assertFalse(
                    lifecycle.start {
                        setupEntered.countDown()
                        awaitIgnoringInterrupts(finishSetup)
                        true
                    },
                )
                startReturned.countDown()
            }.apply { start() }
        setupEntered.awaitOrFail()
        val stopper = Thread { lifecycle.stop() }.apply { start() }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (lifecycle.running.get() && System.nanoTime() < deadline) Thread.yield()
        assertFalse(lifecycle.running.get())
        finishSetup.countDown()
        try {
            hostEntered.awaitOrFail()
            assertFalse("start(false) returned before host cleanup", startReturned.await(200, TimeUnit.MILLISECONDS))
        } finally {
            finishHost.countDown()
            starter.join(5000)
            stopper.join(5000)
        }
        startReturned.awaitOrFail()
        assertFalse(stopper.isAlive)
    }

    @Test
    fun recursiveHostStopAndOtherWorkerStopNeverWaitOnHostPhase() {
        val workerEntered = CountDownLatch(1)
        val callbackEntered = CountDownLatch(1)
        val otherWorkerReturned = CountDownLatch(1)
        val released = CountDownLatch(1)
        lateinit var lifecycle: AudioWorkerLifecycle
        lifecycle =
            AudioWorkerLifecycle(
                unblock = {
                    lifecycle.stop()
                    callbackEntered.countDown()
                    otherWorkerReturned.awaitOrFail()
                },
                release = { released.countDown() },
                log = {},
            )
        assertTrue(
            lifecycle.start {
                lifecycle.launch("capture") {
                    workerEntered.countDown()
                    awaitIgnoringInterrupts(callbackEntered)
                    lifecycle.stop()
                    otherWorkerReturned.countDown()
                }
                true
            },
        )
        workerEntered.awaitOrFail()
        lifecycle.stop()
        released.awaitOrFail()
    }

    @Test
    fun alreadyStoppingStartCannotSkipHostBarrierEvenWhenCallerIsInterrupted() {
        val hostEntered = CountDownLatch(1)
        val finishHost = CountDownLatch(1)
        val startEntered = CountDownLatch(1)
        val startReturned = CountDownLatch(1)
        val interruptPreserved = AtomicInteger()
        val lifecycle =
            AudioWorkerLifecycle(
                unblock = {
                    hostEntered.countDown()
                    awaitIgnoringInterrupts(finishHost)
                },
                release = {},
                log = {},
            )
        assertTrue(lifecycle.start { true })
        val stopper = Thread { lifecycle.stop() }.apply { start() }
        hostEntered.awaitOrFail()
        val starter =
            Thread {
                Thread.currentThread().interrupt()
                startEntered.countDown()
                assertFalse(
                    lifecycle.start {
                        fail("stopped setup executed")
                        true
                    },
                )
                if (Thread.currentThread().isInterrupted) interruptPreserved.incrementAndGet()
                startReturned.countDown()
            }.apply { start() }
        try {
            startEntered.awaitOrFail()
            assertFalse(startReturned.await(200, TimeUnit.MILLISECONDS))
        } finally {
            finishHost.countDown()
            starter.join(5000)
            stopper.join(5000)
        }
        startReturned.awaitOrFail()
        assertEquals(1, interruptPreserved.get())
        assertFalse(stopper.isAlive)
    }

    // Stop during setup cannot clean half-published resources or lose a late worker.
    @Test
    fun stopDuringStartupWaitsForPublicationAndRejectsLateWorker() {
        val setupEntered = CountDownLatch(1)
        val finishSetup = CountDownLatch(1)
        val released = CountDownLatch(1)
        val lateRuns = AtomicInteger()
        val lifecycle =
            AudioWorkerLifecycle(
                unblock = {},
                release = {
                    assertEquals(0L, finishSetup.count)
                    released.countDown()
                },
                log = {},
            )
        val starter =
            Thread {
                lifecycle.start {
                    setupEntered.countDown()
                    awaitIgnoringInterrupts(finishSetup)
                    lifecycle.launch("late") { lateRuns.incrementAndGet() }
                    true
                }
            }.apply { start() }
        setupEntered.awaitOrFail()
        val stopper = Thread { lifecycle.stop() }.apply { start() }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (lifecycle.running.get() && System.nanoTime() < deadline) Thread.yield()
        assertFalse(lifecycle.running.get())
        assertEquals(1L, released.count)
        finishSetup.countDown()
        starter.join(5000)
        stopper.join(5000)
        assertFalse(starter.isAlive)
        assertFalse(stopper.isAlive)
        released.awaitOrFail()
        assertEquals(0, lateRuns.get())
        assertFalse(lifecycle.running.get())
    }

    // Merge fix-auto-repair-pi × stop-race: Medien-Pause (beforeRouteRelease) läuft genau einmal
    // direkt nach dem Stop-CAS – vor running=false, Worker-Interrupt und Quellen-/Routenfreigabe;
    // ein paralleler externer stop() kehrt erst nach Hook + Hostphase zurück.
    @Test
    fun beforeStopRunsOnceBeforeUnblockAndConcurrentExternalStopWaitsForIt() {
        val order = Collections.synchronizedList(mutableListOf<String>())
        val hookEntered = CountDownLatch(1)
        val releaseHook = CountDownLatch(1)
        val hookCalls = AtomicInteger(0)
        val workerInterrupted = CountDownLatch(1)
        lateinit var lifecycle: AudioWorkerLifecycle
        lifecycle =
            AudioWorkerLifecycle(
                unblock = { order += "unblock" },
                release = {},
                log = {},
                beforeStop = {
                    hookCalls.incrementAndGet()
                    order += "hook running=${lifecycle.running.get()}"
                    hookEntered.countDown()
                    awaitIgnoringInterrupts(releaseHook)
                },
            )
        assertTrue(
            lifecycle.start {
                lifecycle.launch("capture", stopOnExit = false) {
                    try {
                        Thread.sleep(10_000)
                    } catch (_: InterruptedException) {
                        order += "interrupted"
                        workerInterrupted.countDown()
                    }
                }
                true
            },
        )
        val first = Thread { lifecycle.stop() }.apply { start() }
        hookEntered.awaitOrFail()
        val secondDone = CountDownLatch(1)
        Thread {
            lifecycle.stop()
            order += "second-returned"
            secondDone.countDown()
        }.start()
        assertFalse("externer stop() darf nicht vor dem Hook zurückkehren", secondDone.await(200, TimeUnit.MILLISECONDS))
        assertFalse("Worker darf während der Pause nicht unterbrochen sein", workerInterrupted.await(0, TimeUnit.MILLISECONDS))
        releaseHook.countDown()
        first.join(5_000)
        secondDone.awaitOrFail()
        workerInterrupted.awaitOrFail()
        assertEquals(1, hookCalls.get())
        assertEquals("hook running=true", order[0])
        assertTrue(order.indexOf("unblock") > 0)
        assertTrue(order.indexOf("second-returned") > order.indexOf("unblock"))
    }
}
