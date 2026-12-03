package io.github.shaonialife.cardeck.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SteeringAssistantLaunchSequenceTest {
    @Test
    fun musicPauseFollowsSnapshotAndFailureNeverRollsBackAfterKeyWasAttempted() {
        for (keyOk in listOf(true, false)) {
            val calls = mutableListOf<String>()
            val dispatcher =
                SteeringAssistantDispatcher(
                    enabled = { true },
                    active = { true },
                    now = { 0L },
                    enqueue = { it() },
                    launch = {
                        calls.add("launch")
                        true
                    },
                    beforeVoice = {
                        calls.add("snapshot")
                        true
                    },
                    pauseMusic = { calls.add("pause") },
                    execute = {
                        calls.add("key")
                        keyOk
                    },
                    afterVoice = { calls.add("voice") },
                    abortMusicBeforeKey = { calls.add("rollback") },
                    abandonMusicAfterKey = { calls.add("abandon") },
                    log = {},
                )
            dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
            assertEquals(
                listOf("launch", "snapshot", "pause", "key", if (keyOk) "voice" else "abandon"),
                calls,
            )
        }
    }

    @Test
    fun cancellationDuringPauseWithoutAnyKeyUsesSafeAbortNotUncertainAbandon() {
        var active = true
        val calls = mutableListOf<String>()
        val dispatcher =
            SteeringAssistantDispatcher(
                enabled = { true },
                active = { active },
                now = { 0L },
                enqueue = { it() },
                launch = { true },
                beforeVoice = { true },
                pauseMusic = {
                    calls.add("pause")
                    active = false
                },
                execute = { error("must not key") },
                afterVoice = { error("must not voice") },
                abortMusicBeforeKey = { calls.add("rollback") },
                abandonMusicAfterKey = { calls.add("abandon") },
                log = {},
            )
        dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
        assertEquals(listOf("pause", "rollback"), calls)
    }

    @Test
    fun displayOrDefaultOwnershipIsRecheckedAfterBlockingMusicPauseBeforeAnyKey() {
        var ready = true
        val calls = mutableListOf<String>()
        val dispatcher =
            SteeringAssistantDispatcher(
                enabled = { true },
                active = { true },
                now = { 0L },
                enqueue = { it() },
                launch = { true },
                beforeVoice = { true },
                pauseMusic = {
                    calls.add("pause")
                    ready = false
                },
                voiceReady = { ready },
                execute = {
                    calls.add("key")
                    true
                },
                afterVoice = { calls.add("voice") },
                abortMusicBeforeKey = { calls.add("abort") },
                log = {},
            )
        dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
        assertEquals(listOf("pause", "abort"), calls)
    }

    @Test
    fun snapshotExceptionReportsClassAndStageWithoutPrivateExceptionPayload() {
        val logs = mutableListOf<String>()
        val dispatcher =
            SteeringAssistantDispatcher(
                enabled = { true },
                active = { true },
                now = { 0L },
                enqueue = { it() },
                launch = { true },
                execute = { error("must not key") },
                beforeVoice = { throw java.util.regex.PatternSyntaxException("PRIVATE PAYLOAD", "PRIVATE REGEX", 0) },
                log = logs::add,
            )
        dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
        assertTrue(logs.any { it.contains("阶段=任务快照") && it.contains("PatternSyntaxException") })
        assertTrue(logs.none { it.contains("PRIVATE") })
    }

    @Test
    fun snapshotPrecedesKeyAndRelayRunsOnlyAfterSuccessfulKey() {
        for (keyOk in listOf(true, false)) {
            val calls = mutableListOf<String>()
            val dispatcher =
                SteeringAssistantDispatcher(
                    enabled = { true },
                    active = { true },
                    now = { 0L },
                    enqueue = { it() },
                    launch = {
                        calls.add("launch")
                        true
                    },
                    beforeVoice = {
                        calls.add("snapshot")
                        true
                    },
                    execute = {
                        calls.add("key")
                        keyOk
                    },
                    afterVoice = { calls.add("relay") },
                    log = {},
                )
            dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
            assertEquals(if (keyOk) listOf("launch", "snapshot", "key", "relay") else listOf("launch", "snapshot", "key"), calls)
        }
    }

    @Test
    fun failedSnapshotOrSessionStopDuringSnapshotSuppressesKey() {
        for (stop in listOf(true, false)) {
            var active = true
            var keys = 0
            val dispatcher =
                SteeringAssistantDispatcher(
                    enabled = { true },
                    active = { active },
                    now = { 0L },
                    enqueue = { it() },
                    launch = { true },
                    beforeVoice = {
                        if (stop) active = false
                        stop
                    },
                    execute = {
                        keys++
                        true
                    },
                    afterVoice = { error("must not relay") },
                    log = {},
                )
            dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
            assertEquals(0, keys)
        }
    }

    @Test
    fun launchesBeforeVoiceAndMeasuresQueueLaunchAndKeyWithMonotonicClock() {
        var clock = 100L
        val pending = mutableListOf<() -> Unit>()
        val calls = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val dispatcher =
            SteeringAssistantDispatcher(
                enabled = { true },
                active = { true },
                now = { clock },
                enqueue = { pending.add(it) },
                launch = {
                    calls.add("launch")
                    clock += 50
                    true
                },
                execute = {
                    calls.add(it)
                    clock += 30
                    true
                },
                log = logs::add,
            )
        dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
        assertTrue(calls.isEmpty())
        clock = 120
        pending.single().invoke()
        assertEquals(listOf("launch", "input keyevent KEYCODE_ASSIST"), calls)
        assertTrue(logs.any { it.contains("接收时刻=100ms") })
        assertTrue(logs.any { it.contains("排队时刻=100ms") })
        assertTrue(logs.any { it.contains("派发时刻=120ms") && it.contains("排队耗时=20ms") })
        assertTrue(logs.any { it.contains("启动开始=120ms") })
        assertTrue(logs.any { it.contains("启动结束=170ms") && it.contains("启动耗时=50ms") })
        assertTrue(logs.any { it.contains("助手键开始=170ms") })
        assertTrue(logs.any { it.contains("助手键结束=200ms") && it.contains("助手键耗时=30ms") })
    }

    @Test
    fun launchFailureOrExceptionNeverFallsBackToPhoneVoiceKey() {
        for (throws in listOf(false, true)) {
            var keys = 0
            val dispatcher =
                SteeringAssistantDispatcher(
                    enabled = { true },
                    active = { true },
                    now = { 0L },
                    enqueue = { it() },
                    launch = { if (throws) error("launch unavailable") else false },
                    execute = {
                        keys++
                        true
                    },
                    log = {},
                )
            dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
            assertEquals(0, keys)
        }
    }

    @Test
    fun stopOrPreferenceChangeDuringBlockingLaunchPreventsVoiceKey() {
        for (stop in listOf(true, false)) {
            var enabled = true
            var active = true
            var launches = 0
            var keys = 0
            val dispatcher =
                SteeringAssistantDispatcher(
                    enabled = { enabled },
                    active = { active },
                    now = { 0L },
                    enqueue = { it() },
                    launch = {
                        launches++
                        if (stop) active = false else enabled = false
                        true
                    },
                    execute = {
                        keys++
                        true
                    },
                    log = {},
                )
            dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
            assertEquals(1, launches)
            assertEquals(0, keys)
        }
    }

    @Test
    fun prewarmAndReleaseDoNotLaunchOrSendVoiceKey() {
        var launches = 0
        var keys = 0
        val dispatcher =
            SteeringAssistantDispatcher(
                enabled = { true },
                active = { true },
                now = { 0L },
                enqueue = { it() },
                launch = {
                    launches++
                    true
                },
                execute = {
                    keys++
                    true
                },
                log = {},
            )
        listOf(1, 3).forEach {
            dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to it)))
        }
        assertEquals(0, launches)
        assertEquals(0, keys)
    }
}
