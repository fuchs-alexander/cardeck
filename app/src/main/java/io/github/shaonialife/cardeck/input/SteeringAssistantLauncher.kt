package io.github.shaonialife.cardeck.input

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import io.github.shaonialife.cardeck.launcher.VirtualLauncher

object SteeringAssistantLauncher {
    fun defaultPackage(
        context: Context,
        log: (String) -> Unit = {},
    ): String? =
        try {
            selectedAssistant(context)?.packageName
        } catch (error: Exception) {
            log("ASSIST: 默认助手读取失败 阶段=默认包归属 异常类型=${error.javaClass.simpleName}")
            null
        }

    private fun selectedAssistant(context: Context): ComponentName? {
        val selected =
            Settings.Secure
                .getString(context.contentResolver, "voice_interaction_service")
                ?.takeIf { it.isNotBlank() }
                ?: Settings.Secure.getString(context.contentResolver, "assistant")
        return selected?.let(ComponentName::unflattenFromString)
    }

    fun launchDefault(
        context: Context,
        log: (String) -> Unit,
        launchApp: (ComponentName) -> Boolean = VirtualLauncher::launchApp,
        onResolved: (ComponentName) -> Unit = {},
    ): Boolean {
        return try {
            // AOSP 两个键都标记 @Readable；读取被 ROM 拒绝时关闭本次请求，不用特权写入。
            val assistant = selectedAssistant(context)
            if (assistant == null) {
                log("ASSIST: 默认助手缺失或组件格式无效，取消车机启动")
                return false
            }
            val component =
                context.packageManager.getLaunchIntentForPackage(assistant.packageName)?.component
            if (component == null || component.packageName != assistant.packageName) {
                log("ASSIST: 默认助手没有可用桌面入口，取消车机启动")
                return false
            }
            // launcher intent 也可能指向非导出的 alias；不能借 Shizuku/root 绕过组件边界。
            val info = context.packageManager.getActivityInfo(component, 0)
            if (!info.exported ||
                !info.enabled ||
                info.applicationInfo?.enabled != true ||
                info.packageName != component.packageName ||
                info.name != component.className
            ) {
                log("ASSIST: 默认助手桌面入口未导出、被停用或元数据不匹配，取消车机启动")
                return false
            }
            // 不能直接 am start：复用完整的布局切换和运行应用列表路径。
            val launched = launchApp(component)
            if (launched) onResolved(component)
            log(if (launched) "ASSIST: 默认助手车机启动命令成功（不代表界面已可见）" else "ASSIST: 默认助手车机启动失败")
            launched
        } catch (error: Exception) {
            log("ASSIST: 默认助手读取或车机启动异常，取消助手键 阶段=默认助手启动 异常类型=${error.javaClass.simpleName}")
            false
        }
    }
}
