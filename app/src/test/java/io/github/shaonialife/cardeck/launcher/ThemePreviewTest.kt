package io.github.shaonialife.cardeck.launcher

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.shaonialife.cardeck.R
import io.github.shaonialife.cardeck.ui.WallpaperStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 主题预览图（无设备，800x480 / 900x540 / 1440x540 × 标准/BMW）：真实 activity_dock_sidebar + item_app_cell 布局，经与
 * DockActivity/GridActivity 相同的 ThemedViews 路径着色，叠在各自主题的壁纸画布上。
 * 几何按 VirtualLauncher.attach：densityDpi = 420×短边/540，dock = 48dp×scale，
 * dock 密度 = densityDpi×scale（scale = 主题默认栏宽，未保存宽度）。
 *
 * 仅当设置环境变量 CARDECK_PREVIEW_OUT（或 -Dcardeck.preview.out）时写 PNG + metrics.txt；
 * 否则只做几何与颜色的合理性断言。模糊（RenderEffect）在软件绘制下不生效，预览不含模糊。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemePreviewTest {
    private val app: Context = ApplicationProvider.getApplicationContext()

    private val outDir: File? =
        (System.getenv("CARDECK_PREVIEW_OUT") ?: System.getProperty("cardeck.preview.out"))
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it).apply { mkdirs() } }

    private companion object {
        const val PHONE_DPI = 420
    }

    data class Metrics(
        val name: String,
        val densityDpi: Int,
        val dockPx: Int,
        val dockDpi: Int,
        val contentPx: Int,
        val dockIconCellPx: Int,
        val homeHeightPx: Int,
        val clockTextPx: Float,
        val gridCellW: Int,
        val gridCellH: Int,
        val gridIconPx: Int,
        /** 桌面图标在视频流中的边长（应用屏超采样后缩回画布应用区）。 */
        val gridIconStreamPx: Int,
    )

    private fun configContext(
        densityDpi: Int,
        widthPx: Int,
        heightPx: Int,
    ): Context {
        val config =
            Configuration(app.resources.configuration).apply {
                this.densityDpi = densityDpi
                screenWidthDp = widthPx * 160 / densityDpi
                screenHeightDp = heightPx * 160 / densityDpi
                orientation = if (widthPx >= heightPx) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            }
        return ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_CarPlaySender_Launcher)
    }

    /** 占位图标：纯色圆角块（AppIcons.rounded 同一路径）。 */
    private fun placeholder(
        color: Int,
        size: Int,
    ): Bitmap = AppIcons.rounded(ColorDrawable(color), size)

    /** 模拟控制器焦点（离屏视图无窗口无法 requestFocus）：直接把 focused 状态压给前/背景。 */
    private fun forceFocused(view: View) {
        val state = intArrayOf(android.R.attr.state_focused, android.R.attr.state_enabled)
        view.foreground?.state = state
        view.background?.state = state
    }

    private fun layoutExactly(
        view: View,
        w: Int,
        h: Int,
    ) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
    }

    private fun render(
        width: Int,
        height: Int,
        theme: String,
    ): Pair<Bitmap, Metrics> {
        app
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        LauncherTheme.set(app, theme)
        val palette = LauncherTheme.palette(theme)

        // ---- 几何（VirtualLauncher.attach / SessionController 同式） ----
        val densityDpi = (420f * minOf(width, height) / 540f).toInt().coerceIn(120, 1680)
        val density = densityDpi / 160f
        val dockScale = DockPrefs.widthPercent(app) / 100f
        val dockPx =
            (VirtualLauncher.DOCK_WIDTH_DP * density * dockScale)
                .toInt()
                .coerceAtLeast((80 * dockScale).toInt().coerceAtLeast(1))
        val dockDpi = (densityDpi * dockScale).toInt().coerceAtLeast(120)
        val contentPx = width - dockPx

        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        // 壁纸：全流画布 aspectFill（桌面与 dock 同源切片）
        val wallpaper = WallpaperStore.aspectFillCanvas(app, width, height)!!
        canvas.drawBitmap(wallpaper, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))

        // ---- 桌面格：应用屏几何同 VirtualLauncher.appDisplayGeometry（手机密度，超采样后
        // 由合成器缩回画布应用区）；手机密度取 420（代表值）；computeCellMetrics 横屏 4×3 ----
        val geom = VirtualLauncher.appDisplayGeometry(contentPx, height, false, PHONE_DPI)
        val gridW = geom.widthPx
        val gridH = geom.heightPx
        val gridCtx = configContext(geom.densityDpi, gridW, gridH)
        val gd = gridCtx.resources.displayMetrics.density
        val usableW = gridW - (2 * 10 * gd).toInt()
        val usableH = gridH - ((8 + 26 + 16) * gd).toInt()
        val cellW = usableW / 4
        val cellH = usableH / 3
        val iconPx = (cellH * 0.63f).toInt().coerceAtMost((cellW * 0.72f).toInt())
        val row =
            LinearLayout(gridCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding((10 * gd).toInt(), (8 * gd).toInt(), (10 * gd).toInt(), 0)
            }
        val tiles =
            listOf(
                "Einstellungen" to null,
                "Maps" to 0xFF4285F4.toInt(),
                "Spotify" to 0xFF1DB954.toInt(),
                "YouTube" to 0xFFEEEEEE.toInt(),
            )
        tiles.forEachIndexed { index, (label, color) ->
            val cell = LayoutInflater.from(gridCtx).inflate(R.layout.item_app_cell, row, false)
            val icon = cell.findViewById<ImageView>(R.id.cellIcon)
            icon.layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
            if (color == null) icon.setImageResource(R.drawable.ic_app_settings) else icon.setImageBitmap(placeholder(color, iconPx))
            cell.findViewById<TextView>(R.id.cellLabel).text = label
            cell.isFocusable = true
            ThemedViews.applyGridCell(cell, theme)
            if (index == 1) forceFocused(cell)
            row.addView(cell, LinearLayout.LayoutParams(cellW, cellH))
        }
        layoutExactly(row, gridW, gridH)
        val gridBmp = Bitmap.createBitmap(gridW, gridH, Bitmap.Config.ARGB_8888)
        row.draw(Canvas(gridBmp))
        canvas.drawBitmap(
            gridBmp,
            null,
            android.graphics.Rect(dockPx, 0, width, height),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )

        // ---- dock 侧栏（DockActivity 同布局/同着色/同字号逻辑） ----
        val dockCtx = configContext(dockDpi, dockPx, height)
        val dockRoot = LayoutInflater.from(dockCtx).inflate(R.layout.activity_dock_sidebar, null) as FrameLayout
        val dm = dockCtx.resources.displayMetrics
        val designScale = dm.densityDpi / 420f
        dockRoot.findViewById<ImageView>(R.id.dockWallpaper).apply {
            layoutParams = FrameLayout.LayoutParams(width, height)
            setImageBitmap(wallpaper)
        }
        val alpha = (DockPrefs.scrimOpacity(app) * 255 / 100).coerceIn(0, 255)
        dockRoot.findViewById<View>(R.id.dockScrim).background = ColorDrawable(Color.argb(alpha, 0, 0, 0))
        if (theme != LauncherTheme.STANDARD) ThemedViews.applyDock(dockRoot, theme)
        val clock = dockRoot.findViewById<TextView>(R.id.dockClock)
        val battery = dockRoot.findViewById<TextView>(R.id.dockBatteryText)
        clock.text = "14:23"
        clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f * designScale)
        battery.text = "78%"
        battery.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * designScale)
        dockRoot.findViewById<View>(R.id.dockBatteryFill).setBackgroundColor(batteryFillColor(theme, 78))
        val apps = dockRoot.findViewById<LinearLayout>(R.id.dockApps)
        val (dockIconPx, pad) = ThemedViews.dockIconMetrics(dm.density, barForm = false)
        listOf(0xFF4285F4.toInt(), 0xFF1DB954.toInt(), 0xFF8E24AA.toInt()).forEachIndexed { index, color ->
            val icon =
                ImageView(dockCtx).apply {
                    setImageBitmap(placeholder(color, dockIconPx))
                    setPadding(pad, pad, pad, pad)
                    ThemedViews.applyDockIcon(this, theme)
                }
            if (index == 1) forceFocused(icon)
            apps.addView(icon, LinearLayout.LayoutParams(dockIconPx + pad * 2, dockIconPx + pad * 2))
        }
        layoutExactly(dockRoot, dockPx, height)
        val bar = dockRoot.findViewById<View>(R.id.dockBatteryBar)
        dockRoot.findViewById<View>(R.id.dockBatteryFill).layoutParams =
            (dockRoot.findViewById<View>(R.id.dockBatteryFill).layoutParams as FrameLayout.LayoutParams).apply {
                this.width = (bar.width * 78 / 100).coerceAtLeast((3 * dm.density).toInt())
            }
        ThemedViews.fitDockTexts(clock, battery, designScale, theme)
        layoutExactly(dockRoot, dockPx, height)
        if (palette != null) {
            // 车内反馈：BMW 窄 dock 时钟铺满可用宽度（不截断）、电量可读
            val avail = clock.width - clock.paddingLeft - clock.paddingRight
            val clockW = clock.paint.measureText(clock.text.toString())
            assertTrue("BMW 时钟应铺满 dock（$clockW / $avail）", clockW >= avail * 0.85f && clockW <= avail)
            val batteryAvail = battery.width - battery.paddingLeft - battery.paddingRight
            assertTrue("BMW 电量字号可读：${battery.textSize}", battery.textSize >= 12f)
            assertTrue("BMW 电量不截断", battery.paint.measureText(battery.text.toString()) <= batteryAvail)
        }
        // 窗口裁剪：真机上 dock 虚拟屏只有 dockPx 宽；离屏 draw 不会按根视图裁剪
        canvas.save()
        canvas.clipRect(0, 0, dockPx, height)
        dockRoot.draw(canvas)
        canvas.restore()

        val name = "${width}x$height-${if (palette == null) "standard" else "bmw"}"
        val metrics =
            Metrics(
                name = name,
                densityDpi = densityDpi,
                dockPx = dockPx,
                dockDpi = dockDpi,
                contentPx = contentPx,
                dockIconCellPx = dockIconPx + pad * 2,
                homeHeightPx = dockRoot.findViewById<View>(R.id.dockHome).height,
                clockTextPx = clock.textSize,
                gridCellW = cellW,
                gridCellH = cellH,
                gridIconPx = iconPx,
                gridIconStreamPx = iconPx * contentPx / gridW,
            )
        return out to metrics
    }

    private fun isRed(c: Int) = Color.red(c) > 150 && Color.green(c) < 60 && Color.blue(c) < 80

    private fun hasRedIn(
        bmp: Bitmap,
        x0: Int,
        x1: Int,
    ): Boolean {
        for (y in 0 until bmp.height step 1) {
            for (x in x0 until x1) if (isRed(bmp.getPixel(x, y))) return true
        }
        return false
    }

    @Test
    fun renderPreviews() {
        val cases =
            listOf(
                Triple(800, 480, LauncherTheme.STANDARD),
                Triple(800, 480, LauncherTheme.BMW_ID6),
                // 900x540：照片估算的实际 CarPlay 区域（未实测），与 1440x540 同高
                Triple(900, 540, LauncherTheme.STANDARD),
                Triple(900, 540, LauncherTheme.BMW_ID6),
                Triple(1440, 540, LauncherTheme.STANDARD),
                Triple(1440, 540, LauncherTheme.BMW_ID6),
            )
        val lines = mutableListOf<String>()
        cases.forEach { (w, h, theme) ->
            val (bmp, m) = render(w, h, theme)
            assertEquals(w, bmp.width)
            assertEquals(h, bmp.height)
            val bmw = theme == LauncherTheme.BMW_ID6
            // 几何：标准 = 100%，BMW = 70%（未保存宽度）
            val expectedDock =
                (48 * ((420f * minOf(w, h) / 540f).toInt() / 160f) * (if (bmw) 0.7f else 1f)).toInt()
            assertEquals(expectedDock, m.dockPx)
            assertEquals(w - m.dockPx, m.contentPx)
            assertTrue("Dock 图标格不超出 dock：$m", m.dockIconCellPx <= m.dockPx)
            // 红色焦点只出现在 BMW；标准 dock 无红色
            assertEquals("dock 红色焦点（${m.name}）", bmw, hasRedIn(bmp, 0, m.dockPx))
            if (!bmw) assertFalse(hasRedIn(bmp, m.dockPx, w))
            lines += m.toString()
            outDir?.let { dir ->
                File(dir, "${m.name}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        outDir?.let { File(it, "metrics.txt").writeText(lines.joinToString("\n") + "\n") }
        lines.forEach(::println)
    }
}
