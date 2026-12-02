package io.github.shaonialife.cardeck.input

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.shaonialife.cardeck.SessionController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class SteeringAssistantRetirementTest {
    @Test
    fun retirementInvalidatesQueuedAssistBeforeBlockedCleanupCompletes() {
        val cleanupEntered = CountDownLatch(1)
        val releaseCleanup = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val context =
            object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
                override fun unregisterReceiver(receiver: BroadcastReceiver) {
                    cleanupEntered.countDown()
                    check(releaseCleanup.await(5, TimeUnit.SECONDS))
                }
            }
        val contextField = SessionController.javaClass.getDeclaredField("appContext").apply { isAccessible = true }
        val receiverField = SessionController.javaClass.getDeclaredField("batteryReceiver").apply { isAccessible = true }
        val previousContext = contextField.get(SessionController)
        val previousReceiver = receiverField.get(SessionController)
        val pending = mutableListOf<() -> Unit>()
        var shellCalls = 0
        val sessionActive = SessionController.steeringAssistantSessionGuard()
        val dispatcher =
            SteeringAssistantDispatcher(
                enabled = { true },
                active = sessionActive,
                now = { 0L },
                enqueue = { pending.add(it) },
                launch = { true },
                execute = {
                    shellCalls++
                    true
                },
                log = {},
            )
        val retire =
            Thread {
                try {
                    SessionController.retireSession(keepDisplays = true, keepPhoneScreen = true)
                } catch (error: Throwable) {
                    failure.set(error)
                }
            }
        try {
            contextField.set(SessionController, context)
            receiverField.set(
                SessionController,
                object : BroadcastReceiver() {
                    override fun onReceive(
                        context: Context?,
                        intent: Intent?,
                    ) = Unit
                },
            )
            dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
            assertEquals(1, pending.size)
            retire.start()
            assertTrue("retireSession must reach blocked cleanup", cleanupEntered.await(5, TimeUnit.SECONDS))
            assertTrue("cleanup still blocked", retire.isAlive)
            pending.single().invoke()
            assertEquals("no assistant launch once retirement begins", 0, shellCalls)
            assertFalse(sessionActive())
        } finally {
            releaseCleanup.countDown()
            retire.join(5000)
            contextField.set(SessionController, previousContext)
            receiverField.set(SessionController, previousReceiver)
        }
        assertFalse("retirement completed", retire.isAlive)
        failure.get()?.let { throw AssertionError("retirement failed", it) }
        assertFalse("old token stays invalid after cleanup", sessionActive())
        assertTrue("new session has fresh token", SessionController.steeringAssistantSessionGuard()())
    }
}
