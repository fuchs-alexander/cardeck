package io.github.shaonialife.cardeck.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class AssistantMusicPauseScopeTest {
    @Test
    fun scopeWatchesOnlyAcknowledgedOwnedVoiceAndRetirementClosesWithoutPlay() {
        var playback = AssistantMusicPlayback.PLAYING
        var callback: ((AssistantMusicState?) -> Unit)? = null
        var plays = 0
        var pauses = 0
        var closed = 0
        var closedObservers = 0
        val player =
            object : AssistantMusicController {
                override val token: Any = "token"
                override val packageName = "music"

                override fun state() = AssistantMusicState(token, true, playback)

                override fun observe(listener: (AssistantMusicState?) -> Unit): AutoCloseable {
                    callback = listener
                    return AutoCloseable {
                        closedObservers++
                        callback = null
                    }
                }

                override fun pause() {
                    pauses++
                    playback = AssistantMusicPlayback.PAUSED
                    callback?.invoke(state())
                }

                override fun play() {
                    plays++
                }
            }
        var poll: (() -> Boolean)? = null
        var expire: (() -> Unit)? = null
        var present = AssistantVoicePresence.PRESENT
        val enteredProbe = CountDownLatch(1)
        val releaseProbe = CountDownLatch(1)
        var blockProbe = false
        val scope =
            AssistantMusicPauseScope(
                ownerFactory = {
                    AssistantMusicPauseOwner(
                        sessions = { listOf(player) },
                        active = { true },
                        route = { "route" },
                        inCall = { false },
                        userVersion = { 0L },
                        commit = { _, _, action ->
                            action()
                            true
                        },
                        now = { 0L },
                        sleep = {},
                        log = {},
                    )
                },
                presence = {
                    if (blockProbe) {
                        enteredProbe.countDown()
                        check(releaseProbe.await(5, TimeUnit.SECONDS))
                    }
                    present
                },
                schedule = { work, deadline ->
                    poll = work
                    expire = deadline
                    AutoCloseable { closed++ }
                },
            )
        scope.beforeKey()
        assertEquals(1, pauses)
        assertTrue("watchdog is armed before the voice key", poll != null && expire != null)
        scope.voiceStarted(AssistantVoiceTask(348, "task", "activity", 10189))
        assertTrue(poll != null)
        assertTrue(poll!!.invoke())
        blockProbe = true
        val stillWatching = AtomicBoolean(true)
        val blocked = Thread { stillWatching.set(poll!!.invoke()) }
        try {
            blocked.start()
            assertTrue(enteredProbe.await(5, TimeUnit.SECONDS))
            expire!!.invoke()
            assertEquals(1, closed)
            assertEquals(1, closedObservers)
        } finally {
            releaseProbe.countDown()
            blocked.join(5000)
        }
        assertFalse(stillWatching.get())
        present = AssistantVoicePresence.ABSENT
        assertFalse(poll!!.invoke())
        assertEquals(0, plays)
        assertEquals(1, closed)
        scope.invalidate()
        scope.beforeKey()
        assertEquals(1, pauses) // 旧代数不能重新拥有播放器。
    }

    @Test
    fun userCommandGatePreventsStaleResumeCommit() {
        val old = AssistantMediaUserIntent.version()
        AssistantMediaUserIntent.record()
        var plays = 0
        assertFalse(AssistantMediaUserIntent.ifUnchanged(old) { plays++ })
        assertEquals(0, plays)
    }
}
