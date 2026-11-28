package io.github.shaonialife.cardeck.launcher

import android.content.ComponentName
import android.content.Context
import io.github.shaonialife.cardeck.R

/**
 * BMW ID6 主题的「快捷入口」：Google Maps / Spotify / SmartTube 一键加到桌面
 * （仅追加、仅已安装者），Google Maps 在未设置（或已卸载）手动地图时设为默认地图。
 * 只写偏好（DesktopApps / DefaultMapPrefs），不拉起任何应用、不自动播放。
 * 触发：切换到 BMW ID6 时自动一次 + 设置页按钮（装完应用后补登记）。
 */
object QuickAccess {
    const val MAPS_PACKAGE = "com.google.android.apps.maps"
    const val SPOTIFY_PACKAGE = "com.spotify.music"

    /** SmartTube 候选包名（按顺序取第一个已安装者；旧包名已废弃，不收录）。 */
    val SMARTTUBE_PACKAGES: List<String> =
        listOf(
            "app.smarttube.fdroid", // F-Droid 版（用户实际安装）
            "org.smarttube.stable", // GitHub Stable（启动入口 com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity）
            "org.smarttube.beta", // 未实测
        )

    /** 目标：显示名（品牌名，不翻译）→ 候选包名（按优先序）。 */
    internal val TARGETS: List<Pair<String, List<String>>> =
        listOf(
            "Google Maps" to listOf(MAPS_PACKAGE),
            "Spotify" to listOf(SPOTIFY_PACKAGE),
            "SmartTube" to SMARTTUBE_PACKAGES,
        )

    fun allCandidatePackages(): List<String> = TARGETS.flatMap { it.second }

    /**
     * 按当前安装状态规划并写入偏好；返回规划（供设置页显示状态行）。
     * [apps] = 桌面扫描清单（与 DesktopApps 选择同一 component 口径）；
     * 扫描里没有的已安装应用回退 PackageManager 启动入口。
     */
    fun apply(
        context: Context,
        apps: List<VirtualLauncher.AppEntry>,
    ): QuickAccessPlan {
        val pm = context.packageManager
        val installed =
            allCandidatePackages().associateWith { pkg ->
                apps.firstOrNull { it.component.packageName == pkg }?.component?.flattenToString()
                    ?: launchComponent(context, pkg)?.flattenToString()
            }
        val manual = DefaultMapPrefs.manualPackage(context)
        val plan =
            planQuickAccess(
                installed = installed,
                // 键缺失时 selected() 返回默认地图勾选——以它为基础追加，保留默认态
                currentDesktopSelection = DesktopApps.selected(context, apps),
                manualMap = manual,
                manualMapResolvable = manual != null && pm.getLaunchIntentForPackage(manual) != null,
            )
        DesktopApps.save(context, plan.selection)
        plan.setDefaultMap?.let { DefaultMapPrefs.set(context, it) }
        return plan
    }

    /** 设置页状态行：「已添加 · 未安装 · 默认地图」按需拼接（品牌名不翻译）。 */
    fun statusText(
        context: Context,
        plan: QuickAccessPlan,
    ): String {
        val parts = mutableListOf<String>()
        if (plan.applied.isNotEmpty()) {
            parts += context.getString(R.string.settings_quick_applied, plan.applied.joinToString(", "))
        }
        if (plan.missing.isNotEmpty()) {
            parts += context.getString(R.string.settings_quick_missing, plan.missing.joinToString(", "))
        }
        plan.setDefaultMap?.let {
            parts += context.getString(R.string.settings_quick_default_map, appLabel(context, it))
        }
        plan.keptMap?.let {
            parts += context.getString(R.string.settings_quick_kept_map, appLabel(context, it))
        }
        return parts.joinToString(" · ")
    }

    private fun appLabel(
        context: Context,
        pkg: String,
    ): String =
        if (pkg == MAPS_PACKAGE) {
            "Google Maps"
        } else {
            runCatching {
                context.packageManager
                    .getApplicationInfo(pkg, 0)
                    .loadLabel(context.packageManager)
                    .toString()
            }.getOrDefault(pkg)
        }

    private fun launchComponent(
        context: Context,
        pkg: String,
    ): ComponentName? {
        val launch = context.packageManager.getLaunchIntentForPackage(pkg) ?: return null
        return launch.component?.takeIf { it.packageName == pkg }
    }
}

/**
 * 快捷入口规划结果。
 *  - [selection]：新的桌面选择（旧选择的超集）
 *  - [setDefaultMap]：需写入的默认地图包名（null = 不改）
 *  - [applied] / [missing]：已在桌面 / 未安装 的目标显示名
 *  - [keptMap]：保留未替换的另一手动地图包名（null = 无冲突）
 */
data class QuickAccessPlan(
    val selection: Set<String>,
    val setDefaultMap: String?,
    val applied: List<String>,
    val missing: List<String>,
    val keptMap: String?,
)

/**
 * 纯函数：[installed] = 候选包名 → 启动 component 字符串（未安装 = null 或缺键）。
 * 只追加；默认地图仅在 Maps 已安装且（无手动地图或手动地图已不可启动）时设置。
 */
internal fun planQuickAccess(
    installed: Map<String, String?>,
    currentDesktopSelection: Set<String>,
    manualMap: String?,
    manualMapResolvable: Boolean,
): QuickAccessPlan {
    val selection = LinkedHashSet(currentDesktopSelection)
    val applied = mutableListOf<String>()
    val missing = mutableListOf<String>()
    QuickAccess.TARGETS.forEach { (name, packages) ->
        val component = packages.firstNotNullOfOrNull { installed[it] }
        if (component == null) {
            missing += name
        } else {
            selection += component
            applied += name
        }
    }
    val mapsInstalled = installed[QuickAccess.MAPS_PACKAGE] != null
    val manualActive = manualMap != null && manualMapResolvable
    val setDefault = if (mapsInstalled && !manualActive) QuickAccess.MAPS_PACKAGE else null
    val kept = if (mapsInstalled && manualActive && manualMap != QuickAccess.MAPS_PACKAGE) manualMap else null
    return QuickAccessPlan(selection, setDefault, applied, missing, kept)
}
