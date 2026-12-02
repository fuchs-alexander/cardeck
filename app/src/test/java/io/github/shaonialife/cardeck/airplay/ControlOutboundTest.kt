package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

class ControlOutboundTest {
    private fun settings(vararg kv: Pair<String, String?>): ControlFlushSettings {
        val map = kv.toMap()
        return ControlFlushSettings.fromProperties { key -> map[key] }
    }

    @Test
    fun defaultsAreFixOnPoll1000TraceOff() {
        val s = settings()
        assertTrue(s.iapFlush)
        assertEquals(1000, s.pollMs)
        assertFalse(s.drainTrace)
        assertEquals("poll=1000ms flush=1", s.summary())
    }

    @Test
    fun releaseDefaultsEqualPropertyDefaults() {
        val d = ControlFlushSettings.DEFAULTS
        assertTrue(d.iapFlush)
        assertEquals(1000, d.pollMs)
        assertFalse(d.drainTrace)
    }

    @Test
    fun iapFlushZeroRestoresLegacy() {
        assertFalse(settings("debug.cardeck.iap_flush" to "0").iapFlush)
        assertFalse(settings("debug.cardeck.iap_flush" to "off").iapFlush)
        assertTrue(settings("debug.cardeck.iap_flush" to "1").iapFlush)
        assertTrue(settings("debug.cardeck.iap_flush" to "garbage").iapFlush)
        assertTrue(settings("debug.cardeck.iap_flush" to " ").iapFlush)
    }

    @Test
    fun pollIsClampedAndInvalidFallsBack() {
        assertEquals(50, settings("debug.cardeck.ctrl_poll_ms" to "50").pollMs)
        assertEquals(20, settings("debug.cardeck.ctrl_poll_ms" to "1").pollMs)
        assertEquals(20, settings("debug.cardeck.ctrl_poll_ms" to "0").pollMs)
        assertEquals(1000, settings("debug.cardeck.ctrl_poll_ms" to "5000").pollMs)
        assertEquals(1000, settings("debug.cardeck.ctrl_poll_ms" to "-3").pollMs)
        assertEquals(1000, settings("debug.cardeck.ctrl_poll_ms" to "abc").pollMs)
        assertEquals(1000, settings("debug.cardeck.ctrl_poll_ms" to "").pollMs)
    }

    @Test
    fun drainTraceParsing() {
        assertTrue(settings("debug.cardeck.ctrl_drain_trace" to "1").drainTrace)
        assertTrue(settings("debug.cardeck.ctrl_drain_trace" to "true").drainTrace)
        assertFalse(settings("debug.cardeck.ctrl_drain_trace" to "0").drainTrace)
        assertFalse(settings("debug.cardeck.ctrl_drain_trace" to "x").drainTrace)
    }

    @Test
    fun traceFormat() {
        assertEquals("CTRLDRAIN +1.234s 120B grund=iap", CtrlDrainTrace.format(1234, 120, "iap"))
        assertEquals("CTRLDRAIN - 7B grund=poll", CtrlDrainTrace.format(null, 7, "poll"))
    }

    @Test
    fun statsSummaryCountsByReasonInFirstSeenOrder() {
        val stats = CtrlDrainStats()
        assertEquals("drains=[]", stats.summary())
        stats.note("iap")
        stats.note("poll")
        stats.note("iap")
        assertEquals("drains=[iap:2,poll:1]", stats.summary())
    }

    @Test
    fun drainReturnsNullWhenNothingQueuedAndDoesNotWrite() {
        val writes = ArrayList<ByteArray>()
        val drainer = ControlOutboundDrainer(Any())
        assertNull(drainer.drain(atomic = true, take = { null }, write = { writes += it }))
        assertNull(drainer.drain(atomic = true, take = { ByteArray(0) }, write = { writes += it }))
        assertNull(drainer.drain(atomic = false, take = { null }, write = { writes += it }))
        assertTrue(writes.isEmpty())
    }

    @Test
    fun legacyTakesOutsideLockAtomicTakesInsideLock() {
        val lock = Any()
        val drainer = ControlOutboundDrainer(lock)
        var heldAtTake: Boolean? = null
        drainer.drain(atomic = false, take = {
            heldAtTake = Thread.holdsLock(lock)
            byteArrayOf(1)
        }, write = { assertTrue(Thread.holdsLock(lock)) })
        assertEquals(false, heldAtTake)
        drainer.drain(atomic = true, take = {
            heldAtTake = Thread.holdsLock(lock)
            byteArrayOf(1)
        }, write = { assertTrue(Thread.holdsLock(lock)) })
        assertEquals(true, heldAtTake)
    }

    @Test
    fun writeErrorsPropagate() {
        val drainer = ControlOutboundDrainer(Any())
        var thrown = false
        try {
            drainer.drain(atomic = true, take = { byteArrayOf(1) }, write = { throw java.io.IOException("boom") })
        } catch (_: java.io.IOException) {
            thrown = true
        }
        assertTrue(thrown)
    }

    /** Nebenläufige atomare Drains: Schreibreihenfolge == Take-Reihenfolge (== Nonce-Reihenfolge). */
    @Test
    fun concurrentAtomicDrainsPreserveTakeOrder() {
        val lock = Any()
        val drainer = ControlOutboundDrainer(lock)
        val seq = AtomicInteger(0)
        val written = java.util.Collections.synchronizedList(ArrayList<Int>())
        val threads = 8
        val perThread = 300
        val start = CountDownLatch(1)
        val pool =
            (0 until threads).map {
                Thread {
                    start.await()
                    repeat(perThread) {
                        drainer.drain(atomic = true, take = {
                            val n = seq.getAndIncrement()
                            Thread.yield() // Fenster zwischen Take und Write
                            byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
                        }, write = { b ->
                            val n =
                                ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
                                    ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
                            written += n
                        })
                    }
                }.apply { start() }
            }
        start.countDown()
        pool.forEach { it.join() }
        assertEquals(threads * perThread, written.size)
        assertEquals((0 until threads * perThread).toList(), written.toList())
    }

    private class ManualExecutor : Executor {
        val tasks = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            tasks.addLast(command)
        }

        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    @Test
    fun schedulerCoalescesBurstsIntoOneTask() {
        val exec = ManualExecutor()
        var runs = 0
        val s = CoalescingFlush(exec) { runs++ }
        s.request()
        s.request()
        s.request()
        assertEquals(1, exec.tasks.size)
        exec.runAll()
        assertEquals(1, runs)
        s.request()
        assertEquals(1, exec.tasks.size)
        exec.runAll()
        assertEquals(2, runs)
    }

    @Test
    fun requestDuringRunSchedulesAnotherRun() {
        val exec = ManualExecutor()
        var runs = 0
        lateinit var s: CoalescingFlush
        s =
            CoalescingFlush(exec) {
                runs++
                if (runs == 1) s.request() // neues Einreihen während des Leerens
            }
        s.request()
        exec.runAll()
        assertEquals(2, runs)
    }

    @Test
    fun schedulerSurvivesTaskExceptionAndRejectedExecution() {
        val exec = ManualExecutor()
        val errors = ArrayList<Throwable>()
        var runs = 0
        val s =
            CoalescingFlush(exec, onError = { errors += it }) {
                runs++
                throw java.io.IOException("socket")
            }
        s.request()
        exec.runAll()
        assertEquals(1, errors.size)
        s.request()
        exec.runAll()
        assertEquals(2, runs)

        val rejecting = Executor { throw java.util.concurrent.RejectedExecutionException("shut") }
        val r = CoalescingFlush(rejecting, onError = { errors += it }) { runs++ }
        r.request()
        r.request() // Flag wurde zurückgesetzt → erneuter Versuch, kein Hängen
        assertEquals(4, errors.size)
    }

    // 审查 2026-12-02：runFlow 每轮 connect 前都 close()——冲洗执行器不得因 close 关闭
    // （否则修复整轮失效：execute 被拒）；空闲后线程自行退出（每连接无线程泄漏）。
    @Test
    fun flushExecutorReleasesIdleThreadAndStaysUsable() {
        val ex = ControlFlushExecutors.create("t-flush", keepAliveMs = 50)
        val first = CountDownLatch(1)
        ex.execute { first.countDown() }
        assertTrue(first.await(2, java.util.concurrent.TimeUnit.SECONDS))
        val deadline = System.currentTimeMillis() + 3_000
        while (ex.poolSize > 0 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(0, ex.poolSize)
        assertFalse(ex.isShutdown)
        val second = CountDownLatch(1)
        ex.execute { second.countDown() }
        assertTrue(second.await(2, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test
    fun flushExecutorRunsTasksSequentiallyOnNamedDaemonThread() {
        val ex = ControlFlushExecutors.create("t-flush2", keepAliveMs = 1_000)
        val names = java.util.Collections.synchronizedList(ArrayList<String>())
        val daemon = java.util.Collections.synchronizedList(ArrayList<Boolean>())
        val done = CountDownLatch(2)
        repeat(2) {
            ex.execute {
                names += Thread.currentThread().name
                daemon += Thread.currentThread().isDaemon
                done.countDown()
            }
        }
        assertTrue(done.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(listOf("t-flush2", "t-flush2"), names.toList())
        assertEquals(listOf(true, true), daemon.toList())
        assertEquals(1, ex.maximumPoolSize)
    }
}
