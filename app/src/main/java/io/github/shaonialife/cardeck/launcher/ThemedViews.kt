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
        root.findViewById<TextView>(R.id.dockBatteryText)?.setTextColor(palette?.text2 ?: STD_BATTERY_TEXT)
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
