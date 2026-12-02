package io.github.shaonialife.cardeck.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteeringAssistantTest {
    private fun command(action: Any?) = mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to action))

    @Test
    fun onlyButtonDownActivatesAndReleaseDoesNotLaunchAgain() {
        val policy = SteeringAssistantPolicy()
        assertFalse(policy.activate(command(1), true, 0))
        assertTrue(policy.activate(command(2), true, 750))
        assertFalse(policy.activate(command(2), true, 3000))
        assertFalse(policy.activate(command(3), true, 3200))
        assertTrue(policy.activate(command(2L), true, 4000))
    }

    @Test
    fun releaseDoesNotBypassDebounceAndUnknownReportsDoNotRearm() {
        val policy = SteeringAssistantPolicy()
        assertTrue(policy.activate(command(2), true, 0))
        assertFalse(policy.activate(command(3), true, 10))
        assertFalse(policy.activate(command(2), true, 20))
        assertFalse(policy.activate(command(99), true, 1200))
        assertFalse(policy.activate(command(2), true, 1300))
        assertFalse(policy.activate(command(3), true, 1400))
        assertTrue(policy.activate(command(2), true, 1500))
    }

    @Test
    fun disabledMalformedAndUnrelatedEventsNeverActivate() {
        val policy = SteeringAssistantPolicy()
        assertFalse(policy.activate(command(2), false, 0))
        listOf(null, "2", 2.0, true, 0, 4, -1, Long.MAX_VALUE).forEach {
            assertFalse(policy.activate(command(it), true, 2000))
        }
        assertFalse(policy.activate(mapOf("type" to "requestSiri", "siriAction" to 2), true, 2000))
        assertFalse(policy.activate(mapOf("type" to "speechActive", "params" to mapOf("siriAction" to 2)), true, 2000))
        assertFalse(policy.activate(mapOf("type" to "requestUI"), true, 2000))
        assertTrue(policy.activate(command(2), true, 2000))
    }

    @Test
    fun dispatchIsQueuedAndUsesAssistWithoutDisplayOverride() {
        val pending = mutableListOf<() -> Unit>()
        val commands = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val dispatcher =
            SteeringAssistantDispatcher(
                enabled = { true },
                active = { true },
                now = { 0L },
                enqueue = { pending.add(it) },
                launch = { true },
                execute = {
                    commands.add(it)
                    true
                },
                log = logs::add,
            )
        dispatcher.onCommand(command(1))
        dispatcher.onCommand(command(2))
        assertEquals(1, pending.size)
        assertTrue(commands.isEmpty())
        pending.removeAt(0).invoke()
        assertEquals(listOf("input keyevent KEYCODE_ASSIST"), commands)
        assertFalse(logs.any { it.contains("语音成功") })
    }

    @Test
    fun queuedRequestIsCancelledIfSettingOrSessionChanges() {
        for (disable in listOf(true, false)) {
            var enabled = true
            var active = true
            val pending = mutableListOf<() -> Unit>()
            var calls = 0
            val dispatcher =
                SteeringAssistantDispatcher(
                    enabled = { enabled },
                    active = { active },
                    now = { 0L },
                    enqueue = { pending.add(it) },
                    launch = { true },
                    execute = {
                        calls++
                        true
                    },
                    log = {},
                )
            dispatcher.onCommand(command(2))
            if (disable) enabled = false else active = false
            pending.single().invoke()
            assertEquals(0, calls)
        }
    }

    @Test
    fun busyAndFailedDispatchNeverBuildBacklogAndCanRecoverAfterRelease() {
        var time = 0L
        val pending = mutableListOf<() -> Unit>()
        var calls = 0
        val dispatcher =
            SteeringAssistantDispatcher(
                enabled = { true },
                active = { true },
                now = { time },
                enqueue = { pending.add(it) },
                launch = { true },
                execute = {
                    calls++
                    error("unavailable")
                },
                log = {},
            )
        dispatcher.onCommand(command(2))
        dispatcher.onCommand(command(3))
        time = 2000
        dispatcher.onCommand(command(2))
        assertEquals(1, pending.size)
        pending.removeAt(0).invoke()
        dispatcher.onCommand(command(3))
        time = 4000
        dispatcher.onCommand(command(2))
        pending.removeAt(0).invoke()
        assertEquals(2, calls)
    }
}
