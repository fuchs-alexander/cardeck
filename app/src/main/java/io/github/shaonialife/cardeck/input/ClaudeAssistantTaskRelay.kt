package io.github.shaonialife.cardeck.input

class ClaudeAssistantTaskRelay(
    private val packageName: () -> String?,
    private val uid: () -> Int?,
    private val display: () -> Int,
    private val active: () -> Boolean,
    private val dump: () -> String?,
    private val move: (Int, Int) -> Boolean,
    private val now: () -> Long,
    private val sleep: (Long) -> Unit,
    private val log: (String) -> Unit,
) {
    private var baseline: Set<Int>? = null
    private var target = -1
    private var ownerUid = -1

    private fun ownsTarget(): Boolean = active() && packageName() == CLAUDE && display() == target && target > 0 && uid() == ownerUid

    fun snapshotBeforeKey(): Boolean {
        baseline = null
        if (packageName() != CLAUDE) return true
        target = display()
        ownerUid = uid() ?: return false
        if (!ownsTarget()) return false
        val snapshot = dump()?.let { ClaudeAssistantTasks.parse(it, ownerUid) }
        if (!ownsTarget() || snapshot == null) {
            log("ASSIST: 无法取得可信的助手任务快照，取消助手键")
            return false
        }
        baseline = snapshot.ids
        log("ASSIST: 助手键前任务快照完成 任务数=${snapshot.ids.size} 目标屏=$target（单调时刻=${now()}ms）")
        return true
    }

    fun moveFreshOverlay(keyFinishedAt: Long): AssistantVoiceTask? {
        val old = baseline ?: return null
        baseline = null

        fun valid(): Boolean = ownsTarget() && now() - keyFinishedAt < 1500L

        fun snapshot(): ClaudeAssistantTasks.Snapshot? {
            if (!valid()) return null
            val parsed = dump()?.let { ClaudeAssistantTasks.parse(it, ownerUid) }
            return parsed?.takeIf { valid() }
        }
        var polls = 0
        while (valid() && polls++ < 16) {
            val current = snapshot() ?: break
            val fresh = current.overlays.filter { it.id !in old }
            if (fresh.size > 1 || current.assistIds.count { it !in old } > 1) {
                log("ASSIST: 新助手任务不唯一，取消迁移")
                return null
            }
            val found = fresh.singleOrNull()
            if (found != null) {
                val owned = AssistantVoiceTask(found.id, found.token, found.activityToken, ownerUid)
                log("ASSIST: 发现新助手任务=${found.id} 发现时刻=${now()}ms 助手键结束到发现=${now() - keyFinishedAt}ms（单调时钟）")
                if (found.display == target) {
                    log("ASSIST: 新助手任务已在车机应用屏，不迁移（不证明收音状态）")
                    return owned
                }
                if (found.display != 0) {
                    log("ASSIST: 新助手任务来源屏非手机屏，取消迁移")
                    return null
                }
                // 再读一次，防止首次发现后任务已经复用、合并或改变所有者。
                val checked = snapshot() ?: break
                if (checked.overlays.filter { it.id !in old }.singleOrNull() != found ||
                    checked.assistIds.filter { it !in old }.toSet() != setOf(found.id) ||
                    !valid()
                ) {
                    log("ASSIST: 助手任务所有权已变化，取消迁移")
                    return null
                }
                val started = now()
                log("ASSIST: 助手任务迁移开始=${started}ms 助手键结束到迁移=${started - keyFinishedAt}ms 任务=${found.id} 目标屏=$target（单调时钟）")
                val ok = move(found.id, target)
                val ended = now()
                log("ASSIST: 助手任务迁移结束=${ended}ms 迁移耗时=${ended - started}ms（单调时钟）")
                if (!ok) {
                    log("ASSIST: 助手任务迁移命令失败，不重试")
                    return owned
                }
                val after = snapshot()
                if (after?.overlays?.any { it.copy(display = found.display) == found && it.display == target } == true) {
                    log("ASSIST: 助手任务迁移后确认位于车机应用屏（不证明收音或车载麦克风）")
                } else {
                    log("ASSIST: 助手任务迁移后未确认或会话已变化，不重试")
                }
                return owned
            }
            if (!valid()) break
            sleep(100L)
        }
        log("ASSIST: 助手任务等待超时、快照不可用或会话已变化，停止迁移")
        return null
    }

    companion object {
        const val CLAUDE = "com.anthropic.claude"
    }
}

/** 仅接受已观察到的 dumpsys 格式；现有桌面任务解析不校验 UID/root，不能用于迁移。 */
internal object ClaudeAssistantTasks {
    fun presence(
        snapshot: Snapshot,
        task: AssistantVoiceTask,
    ): AssistantVoicePresence {
        if (!snapshot.complete) return AssistantVoicePresence.UNKNOWN
        if (task.id !in snapshot.ids) {
            return if (snapshot.assistIds.any { it != task.id }) AssistantVoicePresence.CHANGED else AssistantVoicePresence.ABSENT
        }
        val record = snapshot.tasks[task.id] ?: return AssistantVoicePresence.CHANGED
        val expected =
            "ActivityRecord{${task.activityToken} u${task.uid / 100000} " +
                "com.anthropic.claude/.mainactivity.AppOnlyAssistantOverlay t${task.id}}"
        return if (record.ownershipValid &&
            record.token == task.taskToken &&
            record.uid == task.uid &&
            record.activities == setOf(expected)
        ) {
            AssistantVoicePresence.PRESENT
        } else {
            AssistantVoicePresence.CHANGED
        }
    }

    data class TaskRecord(
        val token: String,
        val uid: Int?,
        val activities: Set<String>,
        val ownershipValid: Boolean,
    )

    data class Overlay(
        val id: Int,
        val token: String,
        val display: Int,
        val activityToken: String,
    )

    data class Snapshot(
        val ids: Set<Int>,
        val overlays: List<Overlay>,
        val assistIds: Set<Int>,
        val complete: Boolean,
        val tasks: Map<Int, TaskRecord>,
    )

    fun parse(
        text: String,
        uid: Int,
    ): Snapshot? {
        if (!text.startsWith("ACTIVITY MANAGER ACTIVITIES") || uid < 10000) return null
        val section = text.substringBefore("ActivityTaskSupervisor state:")
        if (!Regex("""(?m)^Display #0 \(activities from top to bottom\):$""").containsMatchIn(section)) return null
        val structuralIds =
            Regex("""(?m)^[ \t]*\* Task\{[^\n\}]* #(\d+)\b""")
                .findAll(section)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toList()
        val ids = structuralIds.toSet()
        // 只数结构头，不数 rootOfTask 等引用；无效/外包 Task 也不能与有效 Task 共用 ID。
        if (structuralIds.size != ids.size) return null
        val headers = section.lineSequence().count { Regex("""^[ \t]*\* Task\{""").containsMatchIn(it) }
        if (headers != structuralIds.size) return null
        val assistIds =
            Regex("""Task\{[^\n\}]* #(\d+)\b[^\n\}]*com\.anthropic\.claude\.assist\b""")
                .findAll(section)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toSet()
        val overlays = mutableListOf<Overlay>()
        val tasks = mutableMapOf<Int, TaskRecord>()
        var display = -1
        var lines = mutableListOf<String>()

        fun flush() {
            if (lines.isNotEmpty()) {
                parseTask(lines, display, uid)?.let(overlays::add)
                val head = Regex("""^  \* Task\{(\w+) #(\d+)\b""").find(lines.first())
                val taskId = head?.groupValues?.get(2)?.toIntOrNull()
                if (head != null && taskId != null) {
                    val taskUid =
                        Regex("""\bA=(\d+):com\.anthropic\.claude\.assist\b""")
                            .find(lines.first())
                            ?.groupValues
                            ?.get(1)
                            ?.toIntOrNull()
                    val histories = lines.filter { Regex("""^\s*\* Hist\s+#""").containsMatchIn(it) }
                    val activities =
                        histories
                            .mapNotNull {
                                Regex("""ActivityRecord\{[^\}]*\}""").find(it)?.value
                            }.toSet()
                    tasks[taskId] =
                        TaskRecord(
                            head.groupValues[1],
                            taskUid,
                            activities,
                            taskUid != null && parseTask(lines, display, taskUid, requireForeground = false) != null,
                        )
                }
            }
            lines = mutableListOf()
        }
        for (line in section.lineSequence()) {
            val screen = Regex("""^Display #(\d+) \(activities from top to bottom\):$""").matchEntire(line)
            if (screen != null) {
                flush()
                display = screen.groupValues[1].toIntOrNull() ?: -1
            } else if (line.startsWith("  * Task{")) {
                flush()
                lines.add(line)
            } else if (lines.isNotEmpty()) {
                lines.add(line)
            }
        }
        flush()
        // 重复 ID 的 dump 不可信（含别的 display 上的同名副本）。
        return Snapshot(
            ids,
            overlays.filter { candidate -> overlays.count { it.id == candidate.id } == 1 },
            assistIds,
            text.contains("\nActivityTaskSupervisor state:"),
            tasks,
        )
    }

    private fun parseTask(
        lines: List<String>,
        display: Int,
        uid: Int,
        requireForeground: Boolean = true,
    ): Overlay? {
        if (display < 0) return null
        val header =
            Regex("""^  \* Task\{(\w+) #(\d+) type=standard A=(\d+):com\.anthropic\.claude\.assist U=(\d+) (.*)\}$""")
                .matchEntire(lines.first()) ?: return null
        val id = header.groupValues[2].toIntOrNull() ?: return null
        val token = header.groupValues[1]
        if (header.groupValues[3].toIntOrNull() != uid || header.groupValues[4].toIntOrNull() != uid / 100000) return null
        val flags = header.groupValues[5]
        if (!Regex("""\bsz=1\b""").containsMatchIn(flags) ||
            (requireForeground && !Regex("""\bvisible=true\b""").containsMatchIn(flags))
        ) {
            return null
        }
        val rootId =
            Regex("""\brootTaskId=(\d+)\b""")
                .find(flags)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
        if (flags.contains("rootTaskId=") && rootId != id) return null
        if (lines.drop(1).any { Regex("""^\s*\* Task\{""").containsMatchIn(it) }) return null
        val history = lines.filter { Regex("""^\s*\* Hist\s+#""").containsMatchIn(it) }
        if (history.size != 1) return null
        val expected =
            Regex(
                """ActivityRecord\{(\w+) u${uid / 100000} com\.anthropic\.claude/\.mainactivity\.AppOnlyAssistantOverlay t$id\}""",
            )
        val record = expected.find(history.single()) ?: return null
        if (Regex("""ActivityRecord\{[^\}]*\}""").findAll(lines.joinToString("\n")).any { it.value != record.value }) return null
        val top = lines.filter { it.trimStart().startsWith("topResumedActivity=") }
        if (requireForeground && (top.size != 1 || expected.find(top.single())?.value != record.value)) return null
        val root = "rootOfTask=true task=Task{$token #$id type=standard A=$uid:com.anthropic.claude.assist}"

        fun singleField(
            prefix: String,
            expected: String,
        ): Boolean = lines.map { it.trim() }.filter { it.startsWith(prefix) } == listOf(expected)
        if (!singleField("rootOfTask=", root)) return null
        if (!singleField("taskAffinity=", "taskAffinity=$uid:com.anthropic.claude.assist")) return null
        if (!singleField(
                "mActivityComponent=",
                "mActivityComponent=com.anthropic.claude/.mainactivity.AssistantOverlayActivity",
            )
        ) {
            return null
        }
        if (requireForeground && !singleField("state=", "state=RESUMED finishing=false")) return null
        return Overlay(id, token, display, record.groupValues[1])
    }
}
