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
        val musicField = SessionController.javaClass.getDeclaredField("steeringAssistantMusic").apply { isAccessible = true }
        val previousMusic = musicField.get(SessionController)
        var ownersCreated = 0
        val music =
            AssistantMusicPauseScope(
                ownerFactory = {
                    ownersCreated++
                    AssistantMusicPauseOwner(
                        sessions = { emptyList() },
                        active = { true },
                        route = { "route" },
                        inCall = { false },
                        userVersion = { 0L },
                        commit = { _, _, _ -> false },
                        now = { 0L },
                        sleep = {},
                        log = {},
                    )
                },
                presence = { AssistantVoicePresence.UNKNOWN },
                schedule = { _, _ -> AutoCloseable {} },
            )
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
            musicField.set(SessionController, music)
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
            music.beforeKey()
            assertEquals("retirement invalidates music ownership before any cleanup", 0, ownersCreated)
            pending.single().invoke()
            assertEquals("no assistant launch once retirement begins", 0, shellCalls)
            assertFalse(sessionActive())
        } finally {
            releaseCleanup.countDown()
            retire.join(5000)
            contextField.set(SessionController, previousContext)
            receiverField.set(SessionController, previousReceiver)
            musicField.set(SessionController, previousMusic)
        }
        assertFalse("retirement completed", retire.isAlive)
        failure.get()?.let { throw AssertionError("retirement failed", it) }
        assertFalse("old token stays invalid after cleanup", sessionActive())
        assertTrue("new session has fresh token", SessionController.steeringAssistantSessionGuard()())
    }

    @Test
    fun resumeCommitAndRetirementHaveOneSharedLinearizationGate() {
        val enteredCommit = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val enteredCleanup = CountDownLatch(1)
        val failures = AtomicReference<Throwable?>()
        val context =
            object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
                override fun unregisterReceiver(receiver: BroadcastReceiver) {
                    enteredCleanup.countDown()
                }
            }
        val contextField = SessionController.javaClass.getDeclaredField("appContext").apply { isAccessible = true }
        val receiverField = SessionController.javaClass.getDeclaredField("batteryReceiver").apply { isAccessible = true }
        val previousContext = contextField.get(SessionController)
        val previousReceiver = receiverField.get(SessionController)
        val guard = SessionController.steeringAssistantSessionGuard()
        val resume =
            Thread {
                try {
                    SessionController.withSteeringAssistantSession(guard) {
                        enteredCommit.countDown()
                        check(releaseCommit.await(5, TimeUnit.SECONDS))
                    }
                } catch (error: Throwable) {
                    failures.set(error)
                }
            }
        val retire =
            Thread {
                try {
                    SessionController.retireSession(keepDisplays = true, keepPhoneScreen = true)
                } catch (
                    error: Throwable,
                ) {
                    failures.set(error)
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
            resume.start()
            assertTrue(enteredCommit.await(5, TimeUnit.SECONDS))
            retire.start()
            assertFalse("cleanup cannot overtake an already committed targeted play", enteredCleanup.await(100, TimeUnit.MILLISECONDS))
        } finally {
            releaseCommit.countDown()
            resume.join(5000)
            retire.join(5000)
            contextField.set(SessionController, previousContext)
            receiverField.set(SessionController, previousReceiver)
        }
        failures.get()?.let { throw AssertionError(it) }
        assertTrue(enteredCleanup.await(1, TimeUnit.SECONDS))
        var stalePlays = 0
        assertFalse(SessionController.withSteeringAssistantSession(guard) { stalePlays++ })
        assertEquals(0, stalePlays)
    }
}
