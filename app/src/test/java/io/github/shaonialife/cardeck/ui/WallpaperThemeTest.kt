package io.github.shaonialife.cardeck.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import io.github.shaonialife.cardeck.launcher.LauncherTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 壁纸来源随主题：BMW 主题且无用户壁纸 → 代码生成渐变（左上亮、右下近黑、近灰无偏色）；
 * 用户壁纸永远优先。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WallpaperThemeTest {
    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        File(ctx.filesDir, "wallpaper.jpg").delete()
    }

    @After
    fun tearDown() {
        File(ctx.filesDir, "wallpaper.jpg").delete()
    }

    @Test
    fun bmwThemeWithoutUserWallpaperDecodesGradient() {
        LauncherTheme.set(ctx, LauncherTheme.BMW_ID6)
        val bmp = WallpaperStore.decode(ctx, 800)
        assertNotNull(bmp)
        bmp!!
        assertEquals(800, bmp.width)
        assertEquals(450, bmp.height)
        val tl = bmp.getPixel(2, 2)
        val br = bmp.getPixel(bmp.width - 3, bmp.height - 3)
        assertTrue("左上应比右下亮", Color.red(tl) > Color.red(br) + 20)
        assertTrue("右下近 #0A0A0B", Color.red(br) <= 0x10 && Color.blue(br) <= 0x12)
        listOf(tl, br, bmp.getPixel(400, 225)).forEach {
            val chroma = maxOf(Color.red(it), Color.green(it), Color.blue(it)) - minOf(Color.red(it), Color.green(it), Color.blue(it))
            assertTrue("无偏色（无橙）：${Integer.toHexString(it)}", chroma < 12)
        }
    }

    @Test
    fun aspectFillCanvasUsesGradientInBmwTheme() {
        LauncherTheme.set(ctx, LauncherTheme.BMW_ID6)
        val canvas = WallpaperStore.aspectFillCanvas(ctx, 1440, 540)
        assertNotNull(canvas)
        assertTrue(Color.red(canvas!!.getPixel(1, 1)) > Color.red(canvas.getPixel(1438, 538)))
    }

    @Test
    fun userWallpaperAlwaysWinsInBmwTheme() {
        val red = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(0, 200, 0)) }
        File(ctx.filesDir, "wallpaper.jpg").outputStream().use { red.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        LauncherTheme.set(ctx, LauncherTheme.BMW_ID6)
        val bmp = WallpaperStore.decode(ctx, 800)!!
        assertTrue("用户壁纸（绿）优先", Color.green(bmp.getPixel(10, 10)) > 150)
    }
}
