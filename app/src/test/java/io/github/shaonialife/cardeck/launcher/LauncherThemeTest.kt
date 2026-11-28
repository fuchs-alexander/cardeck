package io.github.shaonialife.cardeck.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 桌面主题（Standard / BMW ID6）纯函数回归：主题值归一、dock 宽度默认值随主题、
 * 电量条颜色、壁纸来源判定、BMW 调色板「无橙色」。
 */
class LauncherThemeTest {
    @Test
    fun unknownOrMissingThemeIsStandard() {
        assertEquals(LauncherTheme.STANDARD, normalizeTheme(null))
        assertEquals(LauncherTheme.STANDARD, normalizeTheme(""))
        assertEquals(LauncherTheme.STANDARD, normalizeTheme("bogus"))
        assertEquals(LauncherTheme.STANDARD, normalizeTheme("standard"))
        assertEquals(LauncherTheme.BMW_ID6, normalizeTheme("bmw_id6"))
    }

    /** 未保存宽度：默认值随主题（standard=100，bmw_id6=70）。 */
    @Test
    fun dockWidthDefaultDependsOnTheme() {
        assertEquals(100, effectiveDockWidth(saved = null, theme = LauncherTheme.STANDARD))
        assertEquals(70, effectiveDockWidth(saved = null, theme = LauncherTheme.BMW_ID6))
    }

    /** 用户保存的宽度永远优先（含与主题默认相同/不同的值），并夹在 50..100。 */
    @Test
    fun savedDockWidthAlwaysWins() {
        assertEquals(85, effectiveDockWidth(saved = 85, theme = LauncherTheme.BMW_ID6))
        assertEquals(100, effectiveDockWidth(saved = 100, theme = LauncherTheme.BMW_ID6))
        assertEquals(60, effectiveDockWidth(saved = 60, theme = LauncherTheme.STANDARD))
        assertEquals(50, effectiveDockWidth(saved = 10, theme = LauncherTheme.STANDARD))
        assertEquals(100, effectiveDockWidth(saved = 300, theme = LauncherTheme.BMW_ID6))
    }

    /** 电量条：标准主题保持原绿/红；BMW 白色，≤20% 红色 #C8102E。 */
    @Test
    fun batteryFillColors() {
        assertEquals(0xFF34C759.toInt(), batteryFillColor(LauncherTheme.STANDARD, 80))
        assertEquals(0xFFFF6B6B.toInt(), batteryFillColor(LauncherTheme.STANDARD, 20))
        assertEquals(0xFFFFFFFF.toInt(), batteryFillColor(LauncherTheme.BMW_ID6, 21))
        assertEquals(0xFFC8102E.toInt(), batteryFillColor(LauncherTheme.BMW_ID6, 20))
        assertEquals(0xFFC8102E.toInt(), batteryFillColor(LauncherTheme.BMW_ID6, 3))
    }

    /** 用户壁纸永远优先；否则 BMW → 代码生成渐变，标准 → 内置 asset。 */
    @Test
    fun wallpaperSourceUserAlwaysWins() {
        assertEquals(WallpaperSource.USER, wallpaperSource(hasUserFile = true, theme = LauncherTheme.BMW_ID6))
        assertEquals(WallpaperSource.USER, wallpaperSource(hasUserFile = true, theme = LauncherTheme.STANDARD))
        assertEquals(WallpaperSource.BMW_GRADIENT, wallpaperSource(hasUserFile = false, theme = LauncherTheme.BMW_ID6))
        assertEquals(WallpaperSource.ASSET, wallpaperSource(hasUserFile = false, theme = LauncherTheme.STANDARD))
    }

    @Test
    fun standardHasNoPalette() {
        assertNull(LauncherTheme.palette(LauncherTheme.STANDARD))
    }

    /** BMW 调色板：起始值按已批准草稿；选中色为红（色相 340°–360°/0°–10°），全表无橙色。 */
    @Test
    fun bmwPaletteIsNeutralWithRedSelectionAndNoOrange() {
        val p = LauncherTheme.palette(LauncherTheme.BMW_ID6)!!
        assertEquals(0xFF0A0A0B.toInt(), p.bg)
        assertEquals(0xFFFFFFFF.toInt(), p.text)
        assertEquals(0xFFA8ABB0.toInt(), p.text2)
        assertEquals(0xFF5A5D62.toInt(), p.divider)
        assertEquals(0xFFC8102E.toInt(), p.select)
        assertTrue(isRed(p.select))
        assertTrue(isRed(p.selectFillTop or 0xFF000000.toInt()))
        listOf(p.bg, p.text, p.text2, p.divider, p.surfaceTop, p.surfaceBottom, p.wallpaperTop, p.wallpaperBottom)
            .forEach { assertTrue("中性色应近灰（RGB 极差 < 12）：${Integer.toHexString(it)}", chroma(it) < 12) }
        listOf(p.select, p.selectFillTop, p.batteryLow).forEach {
            assertFalse("禁止橙色：${Integer.toHexString(it)}", isOrange(it))
        }
    }

    private fun rgb(c: Int) = Triple((c shr 16 and 0xFF) / 255f, (c shr 8 and 0xFF) / 255f, (c and 0xFF) / 255f)

    /** RGB 极差（0..255）：深色下比饱和度更能衡量「偏色」。 */
    private fun chroma(c: Int): Int {
        val r = c shr 16 and 0xFF
        val g = c shr 8 and 0xFF
        val b = c and 0xFF
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    private fun saturation(c: Int): Float {
        val (r, g, b) = rgb(c)
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        return if (max == 0f) 0f else (max - min) / max
    }

    private fun hue(c: Int): Float {
        val (r, g, b) = rgb(c)
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        if (d == 0f) return 0f
        val h =
            when (max) {
                r -> ((g - b) / d) % 6f
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            } * 60f
        return if (h < 0) h + 360f else h
    }

    private fun isRed(c: Int): Boolean {
        val h = hue(c)
        return saturation(c) > 0.5f && (h >= 340f || h <= 10f)
    }

    private fun isOrange(c: Int): Boolean {
        val h = hue(c)
        return saturation(c) > 0.3f && h > 12f && h < 45f
    }
}
