package io.github.shaonialife.cardeck.launcher

import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.shaonialife.cardeck.R

/**
 * 主题着色落到视图（DockActivity / GridActivity 与主题预览测试共用同一路径）。
 * 标准主题：恢复布局 XML 原值，不新增任何焦点件——外观与改动前一致。
 */
object ThemedViews {
    /** dock 侧栏/底栏 XML 原色（标准主题）。 */
    private const val STD_CLOCK = 0xFFFFFFFF.toInt()
    private const val STD_BATTERY_TEXT = 0xFFB0B0B8.toInt()
    private const val STD_LINE = 0xFF3A3A3C.toInt()

    /** dock 图标焦点圆角（dp）。 */
    private const val DOCK_FOCUS_RADIUS_DP = 10f

    /** 桌面格焦点圆角（dp，与 focus_ring 一致）。 */
    private const val GRID_FOCUS_RADIUS_DP = 18f

    /** 应用 dock 主题色：时钟/电量文字/电量框/分隔线/回桌面焦点（暗幕与模糊不在此处）。 */
    fun applyDock(
        root: View,
        theme: String,
    ) {
        val palette = LauncherTheme.palette(theme)
        val density = root.resources.displayMetrics.density
        root.findViewById<TextView>(R.id.dockClock)?.setTextColor(palette?.text ?: STD_CLOCK)
        // 车内反馈（2026-11-28）：电量百分比在窄 dock 上看不清 → BMW 用主文字色（白）+ 粗体
        root.findViewById<TextView>(R.id.dockBatteryText)?.apply {
            setTextColor(palette?.text ?: STD_BATTERY_TEXT)
            setTypeface(null, if (palette != null) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        root.findViewById<View>(R.id.dockBatteryBar)?.setBackgroundColor(palette?.divider ?: STD_LINE)
        root.findViewById<View>(R.id.dockDivider)?.setBackgroundColor(palette?.divider ?: STD_LINE)
        root.findViewById<View>(R.id.dockHome)?.let { home ->
            // 原背景 = ?selectableItemBackgroundBorderless（XML）；BMW 叠一层焦点暗红底
            val ripple =
                TypedValue().let { tv ->
                    home.context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                    if (tv.resourceId != 0) ContextCompat.getDrawable(home.context, tv.resourceId) else null
                }
            if (palette == null) {
                home.foreground = null
                home.background = ripple
            } else {
                home.foreground = LauncherTheme.focusRing(palette, density, DOCK_FOCUS_RADIUS_DP)
                val fill = LauncherTheme.focusFill(palette, density, DOCK_FOCUS_RADIUS_DP)
                home.background =
                    if (ripple != null) android.graphics.drawable.LayerDrawable(arrayOf(fill, ripple)) else fill
            }
        }
    }

    /** dock 运行中应用图标：BMW 下加控制器焦点（红框 + 暗红底）；标准主题不动。 */
    fun applyDockIcon(
        icon: View,
        theme: String,
    ) {
        val palette = LauncherTheme.palette(theme) ?: return
        val density = icon.resources.displayMetrics.density
        icon.foreground = LauncherTheme.focusRing(palette, density, DOCK_FOCUS_RADIUS_DP)
        icon.background = LauncherTheme.focusFill(palette, density, DOCK_FOCUS_RADIUS_DP)
    }

    /**
     * 桌面格（item_app_cell）：标准 = focus_ring（#4FC3F7）且标签保持白胶囊；
     * BMW = 红框 + 暗红底，标签 surface 渐变 + 白字 + 1px 分隔线描边。
     */
    fun applyGridCell(
        cell: View,
        theme: String,
    ) {
        val palette = LauncherTheme.palette(theme)
        if (palette == null) {
            cell.foreground = ContextCompat.getDrawable(cell.context, R.drawable.focus_ring)
            return
        }
        val density = cell.resources.displayMetrics.density
        cell.foreground = LauncherTheme.focusRing(palette, density, GRID_FOCUS_RADIUS_DP)
        cell.background = LauncherTheme.focusFill(palette, density, GRID_FOCUS_RADIUS_DP)
        cell.findViewById<TextView>(R.id.cellLabel)?.apply {
            background = LauncherTheme.surface(palette, density, 6f)
            setTextColor(palette.text)
        }
    }

    /** dock 图标尺寸（px）：图标边长与内边距（原 DockActivity.refresh 的计算）。 */
    fun dockIconMetrics(
        density: Float,
        barForm: Boolean,
    ): Pair<Int, Int> = ((if (barForm) 32 else 30) * density).toInt() to (6 * density).toInt()

    /**
     * dock 时钟 + 电量字号。标准主题：电量回到原型 13 设计 px、时钟走原有逐级缩小（与改动前
     * 一致）。BMW（窄 dock，车内反馈 2026-11-28「电量看不清、时钟可铺满」）：时钟按实测宽度
     * 铺满可用宽度，电量放大到最多 [BMW_BATTERY_MAX] 设计 px（不低于 12px 绝对值），均不截断。
     * 文本变化（分钟/电量/充电标记）后需重新调用。
     */
    fun fitDockTexts(
        clock: TextView?,
        battery: TextView?,
        designScale: Float,
        theme: String,
    ) {
        if (LauncherTheme.palette(theme) == null) {
            battery?.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * designScale)
            clock?.let { fitClockText(it, designScale) }
            return
        }
        clock?.let { fitToWidth(it, 12f * designScale, BMW_CLOCK_MAX * designScale) }
        battery?.let { fitToWidth(it, minOf(12f, BMW_BATTERY_MAX * designScale), maxOf(12f, BMW_BATTERY_MAX * designScale)) }
    }

    /** BMW 时钟字号上限（设计 px）：防止极端宽 dock 时字高失控。 */
    private const val BMW_CLOCK_MAX = 48f

    /** BMW 电量字号上限（设计 px）。 */
    private const val BMW_BATTERY_MAX = 22f

    private fun fitToWidth(
        view: TextView,
        minPx: Float,
        maxPx: Float,
    ) {
        val available = view.width - view.paddingLeft - view.paddingRight
        if (available <= 0) return
        val ref = view.textSize
        val measured = view.paint.measureText(view.text.toString())
        var size = fitToWidthPx(measured, ref, available, minPx, maxPx)
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        // 线性估算有偏差（字距/字形取整，800x480 实测 71px > 68px）：超宽时逐级收回
        val text = view.text.toString()
        while (size > minPx && view.paint.measureText(text) > available) {
            size = (size - 0.5f).coerceAtLeast(minPx)
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        }
    }

    /** 逐级缩小时钟字号直至放得下（设计 px × designScale；行程 22→12，对照设计原型）。 */
    fun fitClockText(
        view: TextView,
        designScale: Float,
    ) {
        val available = view.width - view.paddingLeft - view.paddingRight
        if (available <= 0) return
        var size = 22f * designScale
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        val paint = view.paint
        while (size > 12f * designScale && paint.measureText(view.text.toString()) > available) {
            size -= 0.5f * designScale
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        }
    }
}

/**
 * 按参考字号 [refSizePx] 下的实测文字宽度 [measuredAtRef] 线性换算，使文字宽 ≈ [availablePx]
 * 的 98%（留余量防截断/字形误差），结果夹在 [minPx, maxPx]。输入无效时返回参考字号。
 */
internal fun fitToWidthPx(
    measuredAtRef: Float,
    refSizePx: Float,
    availablePx: Int,
    minPx: Float,
    maxPx: Float,
): Float {
    if (measuredAtRef <= 0f || availablePx <= 0 || refSizePx <= 0f) return refSizePx
    return (refSizePx * availablePx * 0.98f / measuredAtRef).coerceIn(minPx, maxPx)
}
