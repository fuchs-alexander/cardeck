package io.github.shaonialife.cardeck.audio.voicemic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VoiceMicWorkerTest {
    @Test fun decodeFailureFinalizesBeforeFallbackAndClosedGenerationCannotEndNewSession() {
        val lease = VoiceMicOwnership(1)
        lease.start(1, 1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var hostCloses = 0
        val order = CopyOnWriteArrayList<String>()
        val worker =
            VoiceMicWorker(
                open = {
                    object : VoiceMicWorker.Resources {
                        override val port = 1234

                        override fun run(running: () -> Boolean) {
                            entered.countDown()
                            release.await()
                            throw java.io.IOException("decoder")
                        }

                        override fun unblock() {}

                        override fun close() {
                            order += "finalized"
                        }
                    }
                },
                setup = { _, attempted ->
                    lease.requestAttempted(1, 1)
                    attempted()
                    true
                },
                fallback = {
                    lease.fallback(1, 1) {
                        hostCloses++
                        true
                    }
                    order += "fallback-checked"
                },
                log = {},
            )
        worker.start()
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        lease.retire() // Host has moved on. A late decoder callback must not stop its new sender.
        release.countDown()
        assertTrue(worker.awaitClosed(3000))
        assertEquals(0, hostCloses)
        assertEquals(listOf("finalized", "fallback-checked"), order)
    }

    @Test fun stopUnblocksThenWorkerFinalizesBeforeExactlyOnceFallback() {
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val done = CountDownLatch(1)
        val order = CopyOnWriteArrayList<String>()
        val worker =
            VoiceMicWorker(
                open = {
                    object : VoiceMicWorker.Resources {
                        override val port = 1234

                        override fun run(running: () -> Boolean) {
                            entered.countDown()
                            unblock.await()
                        }

                        override fun unblock() {
                            order += "socket"
                            unblock.countDown()
                        }

                        override fun close() {
                            order += "codec-wav-key"
                        }
                    }
                },
                setup = { _, attempted ->
                    attempted()
                    true
                },
                fallback = {
                    order += "fallback"
                    done.countDown()
                },
                log = {},
            )
        worker.start()
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        worker.close()
        worker.close()
        assertTrue(done.await(3, TimeUnit.SECONDS))
        assertEquals(listOf("socket", "codec-wav-key", "fallback"), order)
    }

    @Test fun attemptedRequestTimeoutStillFinalizesAndFallsBackButOpenFailureDoesNot() {
        val finished = CountDownLatch(1)
        val order = CopyOnWriteArrayList<String>()
        val worker =
            VoiceMicWorker(
                open = {
                    object : VoiceMicWorker.Resources {
                        override val port = 1234

                        override fun run(running: () -> Boolean) {
                            error("SETUP not accepted")
                        }

                        override fun unblock() {}

                        override fun close() {
                            order += "close"
                        }
                    }
                },
                setup = { _, attempted ->
                    attempted()
                    false
                },
                fallback = {
                    order += "fallback"
                    finished.countDown()
                },
                log = {},
            )
        worker.start()
        assertTrue(finished.await(3, TimeUnit.SECONDS))
        assertEquals(listOf("close", "fallback"), order)
        val unopened =
            VoiceMicWorker(
                open = { throw java.io.IOException("budget") },
                setup = { _, _ -> error("no request") },
                fallback = { error("unsent") },
                log = {},
            )
        unopened.start()
        assertTrue(unopened.awaitClosed(3000))
    }
}
