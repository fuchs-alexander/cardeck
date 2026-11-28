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
 *  - 视频入口为 YouTube（Morphe 版 app.morphe.android.youtube），SmartTube 不再收录。
 * component 用字符串替身（单测环境 ComponentName 为空桩）。
 */
class QuickAccessTest {
    private val maps = "com.google.android.apps.maps/com.google.android.maps.MapsActivity"
    private val spotify = "com.spotify.music/com.spotify.music.MainActivity"
    private val youtube = "app.morphe.android.youtube/com.google.android.youtube.app.honeycomb.Shell\$HomeActivity"
    private val tubeFdroid = "app.smarttube.fdroid/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity"

    private fun installed(vararg components: String): Map<String, String?> {
        val byPkg = components.associateBy { it.substringBefore('/') }
        return QuickAccess.allCandidatePackages().associateWith { byPkg[it] }
    }

    @Test
    fun youtubeMorpheIsTheVideoTarget() {
        assertEquals(listOf("app.morphe.android.youtube"), QuickAccess.YOUTUBE_PACKAGES)
        assertEquals(
            listOf("Google Maps", "Spotify", "YouTube"),
            QuickAccess.TARGETS.map { it.first },
        )
    }

    @Test
    fun allInstalledNothingSetAddsAllAndSetsMaps() {
        val plan =
            planQuickAccess(
                installed = installed(maps, spotify, youtube),
                currentDesktopSelection = setOf("com.autonavi.minimap/.Main"),
                manualMap = null,
                manualMapResolvable = false,
            )
        assertEquals(setOf("com.autonavi.minimap/.Main", maps, spotify, youtube), plan.selection)
        assertEquals(QuickAccess.MAPS_PACKAGE, plan.setDefaultMap)
        assertEquals(listOf("Google Maps", "Spotify", "YouTube"), plan.applied)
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
        assertEquals(listOf("YouTube"), plan.missing)
    }

    /** SmartTube（任一包名）不再是快捷入口：装了也不写入、不报缺失。 */
    @Test
    fun smartTubeIsNoLongerATarget() {
        listOf("app.smarttube.fdroid", "org.smarttube.stable", "org.smarttube.beta").forEach {
            assertTrue(it !in QuickAccess.allCandidatePackages())
        }
        val plan =
            planQuickAccess(
                installed = installed(tubeFdroid) + ("app.smarttube.fdroid" to tubeFdroid),
                currentDesktopSelection = emptySet(),
                manualMap = null,
                manualMapResolvable = false,
            )
        assertTrue(plan.selection.isEmpty())
        assertEquals(listOf("Google Maps", "Spotify", "YouTube"), plan.missing)
    }

    /** 已有的 SmartTube 桌面项（旧版写入）保留：只追加、不删除。 */
    @Test
    fun existingSmartTubeFavoriteIsKept() {
        val plan =
            planQuickAccess(
                installed = installed(youtube),
                currentDesktopSelection = setOf(tubeFdroid),
                manualMap = null,
                manualMapResolvable = false,
            )
        assertEquals(setOf(tubeFdroid, youtube), plan.selection)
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
        assertEquals(listOf("Google Maps", "YouTube"), plan.missing)
    }
}
