package io.github.shaonialife.cardeck.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeAssistantTaskRelayTest {
    @Test
    fun localRealDumpFromManualProbePreservesOwnershipChecks() {
        val source = java.io.File("../../logs/2026-12-02_20-43_8t-assistant-headless/assistant-car-move-before.txt")
        org.junit.Assume.assumeTrue("local private dump is not checked in", source.isFile)
        val parsed = ClaudeAssistantTasks.parse(source.readText(), 10189)
        assertTrue(parsed != null)
        assertEquals(0, parsed!!.overlays.single { it.id == 348 }.display)
    }

    @Test
    fun duplicateStructuralTaskIdInvalidatesSnapshotEvenWhenOtherRootIsForeignOrMalformed() {
        val duplicateRoots =
            listOf(
                "  * Task{foreign #348 type=standard A=10190:example.other U=0 visible=true sz=0}\n",
                task(348, root = false).replace("abc348", "other348"),
            )
        for (duplicate in duplicateRoots) {
            val h = Harness()
            assertTrue(h.relay.snapshotBeforeKey())
            h.state = dump(task(348) + duplicate)
            h.relay.moveFreshOverlay(0)
            assertTrue(h.moves.isEmpty())
            assertFalse("a duplicate baseline must fail closed", h.relay.snapshotBeforeKey())
        }
    }

    private fun task(
        id: Int,
        uid: Int = 10189,
        root: Boolean = true,
        extra: String = "",
    ): String =
        """
  * Task{abc$id #$id type=standard A=$uid:com.anthropic.claude.assist U=0 visible=true sz=1$extra}
    topResumedActivity=ActivityRecord{rec$id u0 com.anthropic.claude/.mainactivity.AppOnlyAssistantOverlay t$id}
    * Hist  #0: ActivityRecord{rec$id u0 com.anthropic.claude/.mainactivity.AppOnlyAssistantOverlay t$id}
      packageName=com.anthropic.claude processName=com.anthropic.claude
      rootOfTask=$root task=Task{abc$id #$id type=standard A=$uid:com.anthropic.claude.assist}
      taskAffinity=$uid:com.anthropic.claude.assist
      mActivityComponent=com.anthropic.claude/.mainactivity.AssistantOverlayActivity
      state=RESUMED finishing=false
"""

    private fun dump(
        tasks: String = "",
        onCar: String = "",
    ) = "ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)\nDisplay #0 (activities from top to bottom):\n" +
        tasks + "\nDisplay #95 (activities from top to bottom):\n" + onCar

    private inner class Harness {
        var clock = 0L
        var active = true
        var display = 95
        var pkg = "com.anthropic.claude"
        var uid = 10189
        var state = dump()
        var read: () -> String? = { state }
        var moveOk = true
        var onSleep: () -> Unit = {}
        val moves = mutableListOf<Pair<Int, Int>>()
        val logs = mutableListOf<String>()
        val relay =
            ClaudeAssistantTaskRelay(
                packageName = { pkg },
                uid = { uid },
                display = { display },
                active = { active },
                dump = { read() },
                move = { taskId, target ->
                    moves.add(taskId to target)
                    state = dump(onCar = task(taskId))
                    moveOk
                },
                now = { clock },
                sleep = {
                    clock += it
                    onSleep()
                },
                log = logs::add,
            )
    }

    @Test
    fun onlyFreshOwnedTopLevelRootMovesAndReadbackConfirmsDisplay() {
        val h = Harness()
        h.state = dump(task(347))
        assertTrue(h.relay.snapshotBeforeKey())
        h.state = dump(task(348) + task(347))
        val owned = h.relay.moveFreshOverlay(0)
        assertEquals(AssistantVoiceTask(348, "abc348", "rec348", 10189), owned)
        assertEquals(listOf(348 to 95), h.moves)
        assertTrue(h.logs.any { it.contains("迁移后确认") })
    }

    @Test
    fun completeSnapshotPresenceUsesTaskIdentityNotVisibleResumedOverlayList() {
        val identity = AssistantVoiceTask(348, "abc348", "rec348", 10189)
        val stopped =
            task(348)
                .replace("visible=true", "visible=false")
                .replace("state=RESUMED", "state=STOPPED")
                .lineSequence()
                .filterNot { it.contains("topResumedActivity=") }
                .joinToString("\n")
        val full = dump(stopped) + "\nActivityTaskSupervisor state:\n"
        val snapshot = ClaudeAssistantTasks.parse(full, 10189)!!
        assertTrue(snapshot.overlays.isEmpty())
        assertEquals(AssistantVoicePresence.PRESENT, ClaudeAssistantTasks.presence(snapshot, identity))
        val absent = ClaudeAssistantTasks.parse(dump() + "\nActivityTaskSupervisor state:\n", 10189)!!
        assertEquals(AssistantVoicePresence.ABSENT, ClaudeAssistantTasks.presence(absent, identity))
        val replaced = ClaudeAssistantTasks.parse(dump(task(349)) + "\nActivityTaskSupervisor state:\n", 10189)!!
        assertEquals(AssistantVoicePresence.CHANGED, ClaudeAssistantTasks.presence(replaced, identity))
        val partial = ClaudeAssistantTasks.parse(dump(), 10189)!!
        assertEquals(AssistantVoicePresence.UNKNOWN, ClaudeAssistantTasks.presence(partial, identity))
        val changed = ClaudeAssistantTasks.parse(full.replace("abc348", "new348"), 10189)!!
        assertEquals(AssistantVoicePresence.CHANGED, ClaudeAssistantTasks.presence(changed, identity))
        for (mutated in listOf(
            full.replace("rootOfTask=true", "rootOfTask=false"),
            full.replace("U=0", "U=9"),
            full.replace(
                "mActivityComponent=com.anthropic.claude/.mainactivity.AssistantOverlayActivity",
                "mActivityComponent=example.other/.Voice",
            ),
        )) {
            assertEquals(
                AssistantVoicePresence.CHANGED,
                ClaudeAssistantTasks.presence(ClaudeAssistantTasks.parse(mutated, 10189)!!, identity),
            )
        }
    }

    @Test
    fun oldTaskOrNoNewTaskTimesOutWithoutMove() {
        val h = Harness()
        h.state = dump(task(347))
        assertTrue(h.relay.snapshotBeforeKey())
        h.relay.moveFreshOverlay(0)
        assertTrue(h.moves.isEmpty())
        assertTrue(h.clock in 1500L..1600L)
        assertTrue(h.logs.any { it.contains("超时") })
    }

    @Test
    fun rejectsMalformedOwnershipSharedNestedOrWrongUidTask() {
        val valid = task(348)
        val variants =
            listOf(
                task(348, uid = 99999),
                task(348, root = false),
                task(348, extra = " rootTaskId=77"),
                valid.replace("sz=1", "sz=2"),
                valid.replace("t348}", "t349}"),
                valid.replace("rootOfTask=true", "rootOfTask=unknown"),
                valid.replace("taskAffinity=10189:", "taskAffinity=99999:"),
                valid.replace("AppOnlyAssistantOverlay", "MainActivity"),
                valid.replace("    * Hist", "    * Task{other #999 type=standard}\n    * Hist"),
                valid + "    * Hist  #1: ActivityRecord{foreign u0 example.other/.Home t348}\n",
            )
        variants.forEach { variant ->
            val h = Harness()
            assertTrue(h.relay.snapshotBeforeKey())
            h.state = dump(variant)
            h.relay.moveFreshOverlay(0)
            assertTrue("must reject $variant", h.moves.isEmpty())
        }
    }

    @Test
    fun alreadyOnCurrentCarDisplayNeedsNoMoveButMustBeFresh() {
        val h = Harness()
        assertTrue(h.relay.snapshotBeforeKey())
        h.state = dump(onCar = task(348))
        h.relay.moveFreshOverlay(0)
        assertTrue(h.moves.isEmpty())
        assertTrue(h.logs.any { it.contains("已在车机应用屏") })
    }

    @Test
    fun cancellationDisplayChangeAndUidChangeDuringPollAbort() {
        for (change in 0..2) {
            val h = Harness()
            assertTrue(h.relay.snapshotBeforeKey())
            h.onSleep = {
                when (change) {
                    0 -> h.active = false
                    1 -> h.display = 96
                    else -> h.uid = 10190
                }
                h.state = dump(task(348))
            }
            h.relay.moveFreshOverlay(0)
            assertTrue(h.moves.isEmpty())
        }
    }

    @Test
    fun revalidationRejectsTaskChangedDuringSecondDump() {
        val h = Harness()
        assertTrue(h.relay.snapshotBeforeKey())
        var reads = 0
        h.read = {
            reads++
            if (reads == 1) dump(task(348)) else dump(task(348, uid = 99999))
        }
        h.relay.moveFreshOverlay(0)
        assertTrue(h.moves.isEmpty())
    }

    @Test
    fun ambiguousFreshTasksOrUnexpectedSourceDisplayNeverMove() {
        for (state in listOf(
            dump(task(348) + task(349)),
            dump(task(348) + task(349, root = false)),
            dump() + "\nDisplay #96 (activities from top to bottom):\n" + task(348),
        )) {
            val h = Harness()
            assertTrue(h.relay.snapshotBeforeKey())
            h.state = state
            h.relay.moveFreshOverlay(0)
            assertTrue(h.moves.isEmpty())
        }
    }

    @Test
    fun failedMoveIsNotRetriedOrReportedAsVoiceSuccess() {
        val h = Harness()
        assertTrue(h.relay.snapshotBeforeKey())
        h.state = dump(task(348))
        h.moveOk = false
        h.relay.moveFreshOverlay(0)
        assertEquals(1, h.moves.size)
        assertTrue(h.logs.any { it.contains("迁移命令失败") })
        assertFalse(h.logs.any { it.contains("迁移后确认") })
    }

    @Test
    fun unreadableSnapshotFailsClosedAndOtherAssistantsSkipAllTaskHeuristics() {
        val h = Harness()
        h.read = { null }
        assertFalse(h.relay.snapshotBeforeKey())
        h.pkg = "example.other"
        assertTrue(h.relay.snapshotBeforeKey())
        h.relay.moveFreshOverlay(0)
        assertTrue(h.moves.isEmpty())
    }

    @Test
    fun ownershipChangeDuringDumpOrDumpExceedingBudgetNeverMoves() {
        for (change in 0..3) {
            val h = Harness()
            assertTrue(h.relay.snapshotBeforeKey())
            h.read = {
                when (change) {
                    0 -> h.active = false
                    1 -> h.display = 96
                    2 -> h.clock += 1600
                    else -> h.pkg = "example.other"
                }
                dump(task(348))
            }
            h.relay.moveFreshOverlay(0)
            assertTrue(h.moves.isEmpty())
        }
    }
}
