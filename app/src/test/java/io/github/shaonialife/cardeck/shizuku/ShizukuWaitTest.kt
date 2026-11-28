package io.github.shaonialife.cardeck.shizuku

import io.github.shaonialife.cardeck.shizuku.ShizukuGate.State
import org.junit.Assert.assertEquals
import org.junit.Test

/** Auto-Start nach Handy-Neustart: Shizuku (Magisk-Autostart) kommt evtl. erst nach dem ACL-Broadcast. */
class ShizukuWaitTest {
    private class FakeClock {
        var now = 0L
        val sleeps = mutableListOf<Long>()

        fun sleep(ms: Long) {
            sleeps += ms
            now += ms
        }
    }

    @Test
    fun readyImmediately_noWait() {
        val clock = FakeClock()
        val s = ShizukuWait.awaitReady(10_000, 500, { State.READY }, clock::sleep) { clock.now }
        assertEquals(State.READY, s)
        assertEquals(emptyList<Long>(), clock.sleeps)
    }

    @Test
    fun becomesReadyAfterBoot_waitsUntilReady() {
        val clock = FakeClock()
        val s =
            ShizukuWait.awaitReady(10_000, 500, { if (clock.now >= 2_000) State.READY else State.NOT_RUNNING }, clock::sleep) {
                clock.now
            }
        assertEquals(State.READY, s)
        assertEquals(2_000L, clock.now)
    }

    @Test
    fun neverStarts_givesUpAtTimeout() {
        val clock = FakeClock()
        val s = ShizukuWait.awaitReady(10_000, 500, { State.NOT_RUNNING }, clock::sleep) { clock.now }
        assertEquals(State.NOT_RUNNING, s)
        assertEquals(10_000L, clock.now)
    }

    @Test
    fun notInstalledOrUnauthorized_doesNotWait() {
        for (st in listOf(State.NOT_INSTALLED, State.UNAUTHORIZED)) {
            val clock = FakeClock()
            assertEquals(st, ShizukuWait.awaitReady(10_000, 500, { st }, clock::sleep) { clock.now })
            assertEquals(0L, clock.now)
        }
    }
}
