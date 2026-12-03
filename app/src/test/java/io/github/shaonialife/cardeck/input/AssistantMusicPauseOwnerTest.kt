package io.github.shaonialife.cardeck.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantMusicPauseOwnerTest {
    private val voice = AssistantVoiceTask(348, "task", "activity", 10189)

    private class Player(
        override val token: Any = "spotify-token",
        override val packageName: String = "com.spotify.music",
        var playback: AssistantMusicPlayback = AssistantMusicPlayback.PLAYING,
        var local: Boolean = true,
    ) : AssistantMusicController {
        var listener: ((AssistantMusicState?) -> Unit)? = null
        var ack = true
        var pauses = 0
        var plays = 0
        var observedBeforePause = false
        var closed = 0
        var onPlay: () -> Unit = {}
        var afterPauseAck: () -> Unit = {}
        var afterPause: () -> Unit = {}
        var beforeRead: () -> Unit = {}

        override fun state(): AssistantMusicState {
            beforeRead()
            return AssistantMusicState(token, local, playback)
        }

        override fun observe(listener: (AssistantMusicState?) -> Unit): AutoCloseable {
            this.listener = listener
            return AutoCloseable {
                closed++
                this.listener = null
            }
        }

        override fun pause() {
            pauses++
            observedBeforePause = listener != null
            if (ack) {
                playback = AssistantMusicPlayback.PAUSED
                listener?.invoke(state())
                afterPauseAck()
            }
            afterPause()
        }

        override fun play() {
            plays++
            onPlay()
        }
    }

    private inner class Harness {
        val player = Player()
        var players: List<AssistantMusicController>? = listOf(player)
        var active = true
        var route: Any? = "route-a"
        var call: Boolean? = false
        var version = 0L
        var clock = 0L
        var beforeCommit: () -> Unit = {}
        val owner =
            AssistantMusicPauseOwner(
                sessions = { players },
                active = { active },
                route = { route },
                inCall = { call },
                userVersion = { version },
                commit = { expectedVersion, expectedRoute, action ->
                    beforeCommit()
                    if (active && route == expectedRoute && version == expectedVersion) {
                        action()
                        true
                    } else {
                        false
                    }
                },
                now = { clock },
                sleep = { clock += it },
                log = {},
            )

        fun start() {
            owner.beforeKey()
            owner.voiceStarted(voice)
        }

        fun end() {
            owner.tick(AssistantVoicePresence.ABSENT)
            owner.tick(AssistantVoicePresence.ABSENT)
        }
    }

    @Test
    fun observesBeforeTargetedPauseAndResumesSameTokenExactlyOnceAfterTwoAbsences() {
        val h = Harness()
        h.start()
        assertEquals(1, h.player.pauses)
        assertTrue(h.player.observedBeforePause)
        assertTrue(h.owner.watching())
        h.owner.tick(AssistantVoicePresence.ABSENT)
        assertEquals(0, h.player.plays)
        h.owner.tick(AssistantVoicePresence.ABSENT)
        h.end()
        assertEquals(1, h.player.plays)
        assertEquals(1, h.player.closed)
        assertFalse(h.owner.watching())
    }

    @Test
    fun alreadyPausedRemoteClaudeMultipleOrUnknownSessionsNeverAcquireResumeRight() {
        for (case in 0..5) {
            val h = Harness()
            when (case) {
                0 -> h.player.playback = AssistantMusicPlayback.PAUSED
                1 -> h.player.local = false
                2 -> h.players = listOf(Player(packageName = "com.anthropic.claude"))
                3 -> h.players = listOf(h.player, Player(token = "other"))
                4 -> h.players = null
                5 -> h.call = null
            }
            h.start()
            h.end()
            assertEquals(0, h.player.pauses)
            assertEquals(0, h.player.plays)
        }
    }

    @Test
    fun pauseAttemptWithoutCallbackAcknowledgementNeverGrantsResumeRight() {
        val h = Harness()
        h.player.ack = false
        h.start()
        assertEquals(1, h.player.pauses)
        assertTrue(h.clock in 300L..500L)
        h.player.playback = AssistantMusicPlayback.PAUSED
        h.end()
        assertEquals(0, h.player.plays)
        assertFalse(h.owner.watching())
    }

    @Test
    fun readbackReturningAfterDeadlineCannotGrantRightWithLateOrEvenTimelyAck() {
        for (timelyAck in listOf(false, true)) {
            val h = Harness()
            h.player.ack = false
            h.player.afterPause = {
                if (timelyAck) {
                    h.player.playback = AssistantMusicPlayback.PAUSED
                    h.player.listener?.invoke(AssistantMusicState(h.player.token, true, AssistantMusicPlayback.PAUSED))
                }
            }
            var blocked = false
            h.player.beforeRead = {
                if (h.player.pauses > 0 && !blocked) {
                    blocked = true
                    h.clock = 401L // 模拟读回阻塞，返回时已越过 400ms 确认窗。
                    h.player.playback = AssistantMusicPlayback.PAUSED
                    if (!timelyAck) {
                        h.player.listener?.invoke(AssistantMusicState(h.player.token, true, AssistantMusicPlayback.PAUSED))
                    }
                }
            }
            h.start()
            assertEquals(1, h.player.pauses)
            assertFalse("readback exceeded deadline; timelyAck=$timelyAck", h.owner.watching())
            h.end()
            assertEquals(0, h.player.plays)
            assertEquals(1, h.player.closed)
        }
    }

    @Test
    fun safeAbortBeforeKeyRollsBackButKeyFailureOrTaskNeverStartedDoesNot() {
        val safe = Harness()
        safe.owner.beforeKey()
        safe.owner.abortBeforeKey(noVoiceConfirmed = true)
        safe.owner.abortBeforeKey(noVoiceConfirmed = true)
        assertEquals(1, safe.player.plays)
        val uncertain = Harness()
        uncertain.owner.beforeKey()
        uncertain.owner.voiceStarted(null)
        uncertain.end()
        assertEquals(0, uncertain.player.plays)
    }

    @Test
    fun stoppedInvisibleTaskIsPresentAndInvalidSnapshotIsNeverEnd() {
        val h = Harness()
        h.start()
        h.owner.tick(AssistantVoicePresence.PRESENT)
        h.owner.tick(AssistantVoicePresence.ABSENT)
        h.owner.tick(AssistantVoicePresence.UNKNOWN)
        h.owner.tick(AssistantVoicePresence.ABSENT)
        assertEquals(0, h.player.plays)
        h.owner.tick(AssistantVoicePresence.PRESENT)
        h.owner.tick(AssistantVoicePresence.ABSENT)
        assertEquals(0, h.player.plays)
    }

    @Test
    fun taskIdentityChangeUserIntentDisconnectOrAudioRouteChangeRevokeResume() {
        for (case in 0..4) {
            val h = Harness()
            h.start()
            when (case) {
                0 -> h.owner.tick(AssistantVoicePresence.CHANGED)
                1 -> h.version++
                2 -> h.active = false
                3 -> h.route = "route-b"
                4 -> h.owner.invalidate()
            }
            h.end()
            assertEquals(0, h.player.plays)
            assertFalse(h.owner.watching())
        }
    }

    @Test
    fun savedTokenMustRemainLocalPausedAndNoOtherPlaybackOrCallMayExist() {
        for (case in 0..4) {
            val h = Harness()
            h.start()
            when (case) {
                0 -> h.player.local = false
                1 -> h.player.playback = AssistantMusicPlayback.PLAYING
                2 -> h.players = listOf(Player(token = "replacement", playback = AssistantMusicPlayback.PAUSED))
                3 -> h.players = listOf(h.player, Player(token = "another-playing"))
                4 -> h.call = true
            }
            h.end()
            assertEquals(0, h.player.plays)
        }
    }

    @Test
    fun retireWinsFinalCommitRaceAndTimeoutNeverBlindlyResumes() {
        val race = Harness()
        race.start()
        race.beforeCommit = {
            race.active = false
            race.owner.invalidate()
        }
        race.end()
        assertEquals(0, race.player.plays)
        val timeout = Harness()
        timeout.start()
        timeout.clock += 300001
        timeout.owner.tick(AssistantVoicePresence.PRESENT)
        timeout.end()
        assertEquals(0, timeout.player.plays)
        assertFalse(timeout.owner.watching())
        val lateCommit = Harness()
        lateCommit.start()
        lateCommit.beforeCommit = { lateCommit.clock = 300001L }
        lateCommit.end()
        assertEquals(0, lateCommit.player.plays)
    }

    @Test
    fun noKeyAloneIsNotProofThatNoVoiceExistsAndCannotAuthorizeRollback() {
        val h = Harness()
        h.owner.beforeKey()
        h.owner.abortBeforeKey(noVoiceConfirmed = false)
        assertEquals(0, h.player.plays)
    }

    @Test
    fun observedPlayAfterOwnPauseAckRevokesEvenIfPlayerIsPausedAgainBeforeKey() {
        val h = Harness()
        h.player.afterPauseAck = {
            h.player.playback = AssistantMusicPlayback.PLAYING
            h.player.listener?.invoke(h.player.state())
            h.player.playback = AssistantMusicPlayback.PAUSED
            h.player.listener?.invoke(h.player.state())
        }
        h.start()
        h.end()
        assertEquals(0, h.player.plays)
        assertFalse(h.owner.watching())
    }
}
