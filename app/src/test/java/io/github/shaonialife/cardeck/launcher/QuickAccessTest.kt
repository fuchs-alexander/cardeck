package io.github.shaonialife.cardeck.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BMW 主题「快捷入口」规划（[planQuickAccess] 纯函数）回归：
 *  - 只追加、不删除桌面已有项；未安装的应用不写入；
 *  - 默认地图仅在 Maps 已安装且（未手动设置 或 手动设置的应用已卸载）时设置；
 *    另有可用的手动地图 → 不替换，只报告；
 *  - SmartTube 按候选表顺序取第一个已安装者。
 * component 用字符串替身（单测环境 ComponentName 为空桩）。
 */
class QuickAccessTest {
    private val maps = "com.google.android.apps.maps/com.google.android.maps.MapsActivity"
    private val spotify = "com.spotify.music/com.spotify.music.MainActivity"
    private val tubeStable = "org.smarttube.stable/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity"
    private val tubeFdroid = "app.smarttube.fdroid/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity"

    private fun installed(vararg components: String): Map<String, String?> {
        val byPkg = components.associateBy { it.substringBefore('/') }
        return QuickAccess.allCandidatePackages().associateWith { byPkg[it] }
    }

    @Test
    fun smartTubeCandidatesInOrder() {
        assertEquals(
            listOf("app.smarttube.fdroid", "org.smarttube.stable", "org.smarttube.beta"),
            QuickAccess.SMARTTUBE_PACKAGES,
        )
    }

    @Test
    fun allInstalledNothingSetAddsAllAndSetsMaps() {
        val plan =
            planQuickAccess(
                installed = installed(maps, spotify, tubeStable),
                currentDesktopSelection = setOf("com.autonavi.minimap/.Main"),
                manualMap = null,
                manualMapResolvable = false,
            )
        assertEquals(setOf("com.autonavi.minimap/.Main", maps, spotify, tubeStable), plan.selection)
        assertEquals(QuickAccess.MAPS_PACKAGE, plan.setDefaultMap)
        assertEquals(listOf("Google Maps", "Spotify", "SmartTube"), plan.applied)
        assertTrue(plan.missing.isEmpty())
        assertNull(plan.keptMap)
    }

    @Test
    fun missingAppsAreReportedNotWritten() {
        val plan =
            planQuickAccess(
                installed = installed(maps, spotify),
                currentDesktopSelection = emptySet(),
                manualMap = null,
                manualMapResolvable = false,
            )
        assertEquals(setOf(maps, spotify), plan.selection)
        assertEquals(listOf("Google Maps", "Spotify"), plan.applied)
        assertEquals(listOf("SmartTube"), plan.missing)
    }

    @Test
    fun smartTubePicksFirstInstalledCandidate() {
        val plan =
            planQuickAccess(
                installed = installed(tubeFdroid, tubeStable),
                currentDesktopSelection = emptySet(),
                manualMap = null,
                manualMapResolvable = false,
            )
        // 两个都装：F-Droid 版优先（用户实际安装的版本）
        assertEquals(setOf(tubeFdroid), plan.selection)
        val onlyStable =
            planQuickAccess(
                installed = installed(tubeStable),
                currentDesktopSelection = emptySet(),
                manualMap = null,
                manualMapResolvable = false,
            )
        assertEquals(setOf(tubeStable), onlyStable.selection)
    }

    /** 旧包名（已废弃）不在候选表内：装了也不识别。 */
    @Test
    fun legacySmartTubePackagesAreIgnored() {
        val legacy =
            listOf("com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta", "com.liskovsoft.smarttubetv")
        legacy.forEach { assertTrue(it !in QuickAccess.allCandidatePackages()) }
    }

    @Test
    fun selectionIsAdditiveOnly() {
        val existing = setOf("a/.A", "b/.B", spotify)
        val plan =
            planQuickAccess(
                installed = installed(spotify),
                currentDesktopSelection = existing,
                manualMap = null,
                manualMapResolvable = false,
            )
        assertTrue(plan.selection.containsAll(existing))
        assertEquals(existing, plan.selection)
    }

    @Test
    fun otherResolvableManualMapIsKeptAndReported() {
        val plan =
            planQuickAccess(
                installed = installed(maps),
                currentDesktopSelection = emptySet(),
                manualMap = "com.autonavi.amapauto",
                manualMapResolvable = true,
            )
        assertNull(plan.setDefaultMap)
        assertEquals("com.autonavi.amapauto", plan.keptMap)
        assertEquals(setOf(maps), plan.selection)
    }

    @Test
    fun uninstalledManualMapIsReplacedByMaps() {
        val plan =
            planQuickAccess(
                installed = installed(maps),
                currentDesktopSelection = emptySet(),
                manualMap = "com.autonavi.amapauto",
                manualMapResolvable = false,
            )
        assertEquals(QuickAccess.MAPS_PACKAGE, plan.setDefaultMap)
        assertNull(plan.keptMap)
    }

    @Test
    fun mapsAlreadyManualNoChange() {
        val plan =
            planQuickAccess(
                installed = installed(maps),
                currentDesktopSelection = emptySet(),
                manualMap = QuickAccess.MAPS_PACKAGE,
                manualMapResolvable = true,
            )
        assertNull(plan.setDefaultMap)
        assertNull(plan.keptMap)
    }

    @Test
    fun mapsNotInstalledNeverSetsDefault() {
        val plan =
            planQuickAccess(
                installed = installed(spotify),
                currentDesktopSelection = emptySet(),
                manualMap = null,
                manualMapResolvable = false,
            )
        assertNull(plan.setDefaultMap)
        assertEquals(listOf("Google Maps", "SmartTube"), plan.missing)
    }
}
