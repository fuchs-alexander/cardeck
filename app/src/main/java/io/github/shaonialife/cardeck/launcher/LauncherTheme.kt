package io.github.shaonialife.cardeck.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import io.github.shaonialife.cardeck.ui.WallpaperStore

/**
 * 桌面主题（SharedPreferences "settings" / key launcherTheme）：
 *  - standard（默认，键缺失即此值）：现有外观，逐像素不变；
 *  - bmw_id6：BMW iDrive ID6 风格（中性黑/炭灰 + 银灰渐变、白字、细银灰分隔线，
 *    选中 = 窄红框 + 暗红渐变；**无橙色**）。
 * 切换即通知 DockPrefs 监听器（dock/桌面即时重绘）并标记壁纸变更。
 */
object LauncherTheme {
    const val STANDARD = "standard"
    const val BMW_ID6 = "bmw_id6"

    private const val PREFS_NAME = "settings"
    private const val KEY_THEME = "launcherTheme"

    /** 主题色（ARGB）。 */
    data class Palette(
        val bg: Int,
        val wallpaperTop: Int,
        val wallpaperBottom: Int,
        val surfaceTop: Int,
        val surfaceBottom: Int,
        val divider: Int,
        val text: Int,
        val text2: Int,
        val select: Int,
        val selectFillTop: Int,
        val batteryFill: Int,
        val batteryLow: Int,
    )

    /**
     * BMW ID6 调色板——**起始值（取自已批准草稿），未实测**；参照为用户 G11 iDrive
     * 照片，必要时按车内截图校正。
     */
    private val BMW_PALETTE =
        Palette(
            bg = 0xFF0A0A0B.toInt(),
            wallpaperTop = 0xFF2A2C30.toInt(),
            wallpaperBottom = 0xFF0A0A0B.toInt(),
            surfaceTop = 0xFF26282C.toInt(),
            surfaceBottom = 0xFF17181A.toInt(),
            divider = 0xFF5A5D62.toInt(),
            text = 0xFFFFFFFF.toInt(),
            text2 = 0xFFA8ABB0.toInt(),
            select = 0xFFC8102E.toInt(),
            // 选中填充：暗红 ~80% alpha → 透明
            selectFillTop = 0xCC5A0A12.toInt(),
            batteryFill = 0xFFFFFFFF.toInt(),
            batteryLow = 0xFFC8102E.toInt(),
        )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun current(context: Context): String = normalizeTheme(prefs(context).getString(KEY_THEME, null))

    fun isBmw(context: Context): Boolean = current(context) == BMW_ID6

    /** 保存主题并通知（dock/桌面监听 DockPrefs；壁纸经 markChanged 重载）。不写 dock 宽度。 */
    fun set(
        context: Context,
        theme: String,
    ) {
        prefs(context).edit().putString(KEY_THEME, normalizeTheme(theme)).apply()
        DockPrefs.notifyChanged()
        WallpaperStore.markChanged()
    }

    /** null = 标准主题（调用方保持原样，不做任何覆盖）。 */
    fun palette(theme: String): Palette? = if (normalizeTheme(theme) == BMW_ID6) BMW_PALETTE else null

    fun palette(context: Context): Palette? = palette(current(context))

    // ---- 绘制件（BMW 专用；标准主题不调用） ----

    /** 焦点外框（作 foreground）：聚焦时 3dp 红框，其余透明。 */
    fun focusRing(
        palette: Palette,
        density: Float,
        radiusDp: Float,
    ): Drawable =
        StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                GradientDrawable().apply {
                    cornerRadius = radiusDp * density
                    setColor(0)
                    setStroke((3 * density).toInt().coerceAtLeast(1), palette.select)
                },
            )
            addState(intArrayOf(), GradientDrawable().apply { setColor(0) })
        }

    /** 焦点底色（作 background，画在图标之下）：聚焦时暗红渐变（上→下淡出）。 */
    fun focusFill(
        palette: Palette,
        density: Float,
        radiusDp: Float,
    ): Drawable =
        StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(palette.selectFillTop, palette.selectFillTop and 0x00FFFFFF),
                ).apply { cornerRadius = radiusDp * density },
            )
            addState(intArrayOf(), GradientDrawable().apply { setColor(0) })
        }

    /** 标签/卡片面：surface 竖向渐变 + 1px 分隔线描边。 */
    fun surface(
        palette: Palette,
        density: Float,
        radiusDp: Float,
    ): Drawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(palette.surfaceTop, palette.surfaceBottom),
        ).apply {
            cornerRadius = radiusDp * density
            setStroke(1, palette.divider)
        }

    /**
     * BMW 壁纸位图（代码生成，替代 assets 默认壁纸；与 asset 同走 decode→aspectFill）：
     * 左上 #2A2C30 → 右下 #0A0A0B 的对角渐变，左上角叠一层很淡的银色径向高光。
     * 16:9，长边 ≤ [maxSize]（上限 1920——平滑渐变放大无损）。
     */
    fun bmwWallpaper(
        palette: Palette,
        maxSize: Int,
    ): Bitmap {
        val w = maxSize.coerceIn(16, 1920)
        val h = (w * 9 / 16).coerceAtLeast(9)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        paint.shader =
            LinearGradient(
                0f,
                0f,
                w * 0.55f,
                h.toFloat(),
                palette.wallpaperTop,
                palette.wallpaperBottom,
                Shader.TileMode.CLAMP,
            )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        // 银色高光：白 ~10% alpha，半径 0.9×高，圆心在左上外侧——只留柔和余晖
        paint.shader =
            RadialGradient(
                w * 0.08f,
                -h * 0.15f,
                h * 0.9f,
                intArrayOf(0x1AFFFFFF, 0x08FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        return bitmap
    }
}

/** 壁纸来源：用户文件永远优先。 */
enum class WallpaperSource { USER, ASSET, BMW_GRADIENT }

/** 未知/缺失值一律 standard。 */
internal fun normalizeTheme(raw: String?): String = if (raw == LauncherTheme.BMW_ID6) LauncherTheme.BMW_ID6 else LauncherTheme.STANDARD

/** dock 宽度：已保存值优先（夹 50..100）；未保存时默认随主题（standard 100 / bmw_id6 70）。 */
internal fun effectiveDockWidth(
    saved: Int?,
    theme: String,
): Int {
    val default = if (normalizeTheme(theme) == LauncherTheme.BMW_ID6) 70 else DockPrefs.WIDTH_DEFAULT
    return (saved ?: default).coerceIn(DockPrefs.WIDTH_MIN, DockPrefs.WIDTH_MAX)
}

/** 电量条填充色（标准主题保持原绿/红）。 */
internal fun batteryFillColor(
    theme: String,
    percent: Int,
): Int {
    val palette = LauncherTheme.palette(theme)
    val low = percent <= 20
    return when {
        palette == null -> if (low) 0xFFFF6B6B.toInt() else 0xFF34C759.toInt()
        low -> palette.batteryLow
        else -> palette.batteryFill
    }
}

internal fun wallpaperSource(
    hasUserFile: Boolean,
    theme: String,
): WallpaperSource =
    when {
        hasUserFile -> WallpaperSource.USER
        normalizeTheme(theme) == LauncherTheme.BMW_ID6 -> WallpaperSource.BMW_GRADIENT
        else -> WallpaperSource.ASSET
    }
