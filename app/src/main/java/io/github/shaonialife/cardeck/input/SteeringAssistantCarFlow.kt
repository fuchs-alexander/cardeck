package io.github.shaonialife.cardeck.input

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import io.github.shaonialife.cardeck.launcher.VirtualLauncher
import io.github.shaonialife.cardeck.shizuku.Shell

/** 与桌面/系统的接线集中在此；仍在已有 Bg 任务中串行执行，不创建新服务。 */
object SteeringAssistantCarFlow {
    private fun appDisplayRoute(
        context: Context,
        pkg: String,
    ): Boolean =
        !(VirtualLauncher.pinnedCardActive && VirtualLauncher.pinnedComponent?.packageName == pkg) &&
            !VirtualLauncher.isMapPackage(context, pkg)

    fun create(
        context: Context,
        enabled: () -> Boolean,
        active: () -> Boolean,
        enqueue: (() -> Unit) -> Unit,
        log: (String) -> Unit,
        now: () -> Long = SystemClock::uptimeMillis,
        exec: (String, Long) -> Shell.Result = Shell::exec,
        launchApp: (ComponentName) -> Boolean = VirtualLauncher::launchApp,
        display: () -> Int = { VirtualLauncher.appDisplayId },
        sleep: (Long) -> Unit = Thread::sleep,
    ): SteeringAssistantDispatcher {
        var launched: ComponentName? = null
        var launchDisplay = -1
        val stillSelected = {
            enabled() &&
                active() &&
                launchDisplay > 0 &&
                display() == launchDisplay &&
                launched != null &&
                SteeringAssistantLauncher.defaultPackage(context) == launched?.packageName &&
                launched?.packageName?.let { appDisplayRoute(context, it) } == true
        }
        val relay =
            ClaudeAssistantTaskRelay(
                packageName = { launched?.packageName },
                uid = {
                    try {
                        launched?.packageName?.let { context.packageManager.getApplicationInfo(it, 0).uid }
                    } catch (_: Exception) {
                        null
                    }
                },
                display = display,
                active = stillSelected,
                dump = {
                    val result = exec("dumpsys activity activities", 750L)
                    result.output.takeIf { result.ok }
                },
                move = { task, target ->
                    val result = exec("am display move-stack $task $target", 750L)
                    result.ok &&
                        !result.output.contains("Error:", ignoreCase = true) &&
                        !result.output.contains("Exception", ignoreCase = true)
                },
                now = now,
                sleep = sleep,
                log = log,
            )
        return SteeringAssistantDispatcher(
            enabled = enabled,
            active = active,
            now = now,
            enqueue = enqueue,
            launch = {
                launched = null
                launchDisplay = display()
                if (launchDisplay <= 0 || !enabled() || !active()) {
                    log("ASSIST: 车机应用屏或会话不可用，取消启动")
                    false
                } else {
                    SteeringAssistantLauncher.launchDefault(
                        context,
                        log,
                        launchApp = { component ->
                            if (!appDisplayRoute(context, component.packageName)) {
                                log("ASSIST: 默认助手使用固定屏或地图屏路由，取消车机应用屏启动")
                                false
                            } else {
                                enabled() &&
                                    active() &&
                                    display() == launchDisplay &&
                                    SteeringAssistantLauncher.defaultPackage(context) == component.packageName &&
                                    launchApp(component)
                            }
                        },
                        onResolved = { launched = it },
                    )
                }
            },
            execute = { exec(it, 3000L).ok },
            log = log,
            beforeVoice = { stillSelected() && relay.snapshotBeforeKey() },
            afterVoice = relay::moveFreshOverlay,
        )
    }
}
