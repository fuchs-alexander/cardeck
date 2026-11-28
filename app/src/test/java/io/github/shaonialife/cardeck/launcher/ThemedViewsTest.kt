package io.github.shaonialife.cardeck.launcher

import android.app.Application
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.shaonialife.cardeck.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 主题着色落到真实布局上（Robolectric 加载 activity_dock_sidebar / item_app_cell）：
 * BMW → 主题色 + 红色焦点；切回标准 → 恢复 XML 原值、无新增焦点件。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemedViewsTest {
    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext<Application>().also { it.setTheme(R.style.Theme_CarPlaySender_Launcher) }
    }

    private fun bgColor(v: View) = (v.background as ColorDrawable).color

    @Test
    fun dockSidebarBmwThenStandardRestoresXmlValues() {
        val root = LayoutInflater.from(ctx).inflate(R.layout.activity_dock_sidebar, null)
        val clock = root.findViewById<TextView>(R.id.dockClock)
        val battery = root.findViewById<TextView>(R.id.dockBatteryText)
        val bar = root.findViewById<View>(R.id.dockBatteryBar)
        val divider = root.findViewById<View>(R.id.dockDivider)
        val home = root.findViewById<ImageView>(R.id.dockHome)
        // XML 原值（标准主题基准）
        assertEquals(0xFFB0B0B8.toInt(), battery.currentTextColor)
        assertEquals(0xFF3A3A3C.toInt(), bgColor(divider))
        assertNull(home.foreground)

        ThemedViews.applyDock(root, LauncherTheme.BMW_ID6)
        assertEquals(0xFFFFFFFF.toInt(), clock.currentTextColor)
        // 车内反馈（2026-11-28）：电量百分比看不清 → BMW 下电量文字用主文字色（白）
        assertEquals(0xFFFFFFFF.toInt(), battery.currentTextColor)
        assertEquals(0xFF5A5D62.toInt(), bgColor(bar))
        assertEquals(0xFF5A5D62.toInt(), bgColor(divider))
        assertNotNull(home.foreground)

        ThemedViews.applyDock(root, LauncherTheme.STANDARD)
        assertEquals(0xFFFFFFFF.toInt(), clock.currentTextColor)
        assertEquals(0xFFB0B0B8.toInt(), battery.currentTextColor)
        assertEquals(0xFF3A3A3C.toInt(), bgColor(bar))
        assertEquals(0xFF3A3A3C.toInt(), bgColor(divider))
        assertNull(home.foreground)
    }

    @Test
    fun dockIconFocusOnlyInBmw() {
        val std = ImageView(ctx)
        ThemedViews.applyDockIcon(std, LauncherTheme.STANDARD)
        assertNull(std.foreground)
        assertNull(std.background)
        val bmw = ImageView(ctx)
        ThemedViews.applyDockIcon(bmw, LauncherTheme.BMW_ID6)
        assertNotNull(bmw.foreground)
        assertNotNull(bmw.background)
    }

    @Test
    fun gridCellLabelAndRing() {
        val std = LayoutInflater.from(ctx).inflate(R.layout.item_app_cell, null)
        ThemedViews.applyGridCell(std, LauncherTheme.STANDARD)
        assertEquals(0xFF111111.toInt(), std.findViewById<TextView>(R.id.cellLabel).currentTextColor)
        assertNotNull("标准主题仍用 focus_ring", std.foreground)

        val bmw = LayoutInflater.from(ctx).inflate(R.layout.item_app_cell, null)
        ThemedViews.applyGridCell(bmw, LauncherTheme.BMW_ID6)
        assertEquals(0xFFFFFFFF.toInt(), bmw.findViewById<TextView>(R.id.cellLabel).currentTextColor)
        assertNotNull(bmw.foreground)
        assertNotNull(bmw.background)
    }
}
