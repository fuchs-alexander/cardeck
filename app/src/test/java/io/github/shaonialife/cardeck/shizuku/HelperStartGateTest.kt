package io.github.shaonialife.cardeck.shizuku

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class HelperStartGateTest {
    @Test
    fun cancelledDelayedHelperCannotRegisterAfterLauncherWasKilled() {
        val gate = HelperStartGate()
        gate.cancel()
        gate.permit()
        assertThrows(IllegalStateException::class.java) { gate.awaitPermission() }
        assertThrows(IllegalStateException::class.java) { gate.ensureActive() }
    }

    @Test
    fun noRegistrationBeforeVerifiedHostPermission() {
        val gate = HelperStartGate()
        val waiting = CountDownLatch(1)
        val registered = AtomicBoolean(false)
        val worker =
            Thread {
                waiting.countDown()
                gate.awaitPermission()
                gate.ensureActive()
                registered.set(true)
            }
        worker.start()
        try {
            assertTrue(waiting.await(1, TimeUnit.SECONDS))
            worker.join(100)
            assertFalse(registered.get())
        } finally {
            gate.permit()
            worker.join(1000)
        }
        assertTrue(registered.get())
    }
}
