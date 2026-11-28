package io.github.shaonialife.cardeck.launcher

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.shaonialife.cardeck.ui.WallpaperStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 主题偏好与 dock 宽度的持久化语义（Robolectric：真实 SharedPreferences）：
 *  - 未设置 → standard；
 *  - 切换主题通知 DockPrefs 监听器并递增壁纸版本；
 *  - 切换主题**从不**写 dockWidthPercent；未保存时宽度默认随主题，保存值永远优先。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LauncherThemePrefsTest {
    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun prefs() = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Test
    fun defaultIsStandard() {
        assertEquals(LauncherTheme.STANDARD, LauncherTheme.current(ctx))
        assertEquals(100, DockPrefs.widthPercent(ctx))
    }

    @Test
    fun setThemeNotifiesAndBumpsWallpaper() {
        var notified = 0
        val listener: () -> Unit = { notified++ }
        DockPrefs.addListener(listener)
        val before = WallpaperStore.version
        try {
            LauncherTheme.set(ctx, LauncherTheme.BMW_ID6)
        } finally {
            DockPrefs.removeListener(listener)
        }
        assertEquals(LauncherTheme.BMW_ID6, LauncherTheme.current(ctx))
        assertEquals("launcherTheme 键名", "bmw_id6", prefs().getString("launcherTheme", null))
        assertEquals(1, notified)
        assertTrue(WallpaperStore.version > before)
    }

    @Test
    fun themeSwitchNeverWritesDockWidth() {
        LauncherTheme.set(ctx, LauncherTheme.BMW_ID6)
        assertFalse(prefs().contains("dockWidthPercent"))
        assertEquals(70, DockPrefs.widthPercent(ctx))
        LauncherTheme.set(ctx, LauncherTheme.STANDARD)
        assertFalse(prefs().contains("dockWidthPercent"))
        assertEquals(100, DockPrefs.widthPercent(ctx))
    }

    @Test
    fun savedWidthWinsOverThemeDefault() {
        DockPrefs.setWidthPercent(ctx, 85)
        LauncherTheme.set(ctx, LauncherTheme.BMW_ID6)
        assertEquals(85, DockPrefs.widthPercent(ctx))
        DockPrefs.setWidthPercent(ctx, 100)
        assertEquals(100, DockPrefs.widthPercent(ctx))
        LauncherTheme.set(ctx, LauncherTheme.STANDARD)
        assertEquals(100, DockPrefs.widthPercent(ctx))
    }
}
