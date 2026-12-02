package io.github.shaonialife.cardeck.launcher

/**
 * 保留屏复用后的「补帧」策略（纯逻辑，单测钉死）。
 *
 * 背景（2026-12-02 G11 实测，logs/2026-12-02_20-23_8t-dock-black）：复用保留屏时
 * attach 新建 DualDisplayComposer（新 SurfaceTexture，hasContent=false），旧屏只经
 * setDisplaySurface 接上新 surface。SurfaceFlinger 对内容不变的虚拟屏不会主动往新
 * surface 合成一帧——静态的 dock（Activity 已 RESUMED、不会重绘）于是一直没有首帧，
 * 合成器跳过 dock 层，左侧只剩清屏色（黑条，无时钟/电量/壁纸），直到时钟分钟刷新
 * 或运行中应用变化才偶然恢复。全新建屏时 Activity 首次绘制天然产生首帧，不受影响。
 *
 * 对策：复用成功的屏上自有 Activity（dock / 桌面网格）主动 invalidate 若干次，
 * 让 SF 产生新帧。多次是为了覆盖 setDisplaySurface 在 SF 侧异步生效的窗口。
 */
internal object ReusedDisplayRedraw {
    /** 补帧时刻（相对 attach 完成，ms）：立即 + 两次兜底。 */
    val KICK_DELAYS_MS: List<Long> = listOf(0L, 300L, 1_000L)

    /**
     * 该屏是否需要补帧：仅当本轮是复用、且保留 id 有效并被原样接回（未回退新建）。
     * 新建屏返回空——全新会话行为不变。
     */
    fun kickDelays(
        reuse: Boolean,
        retainedId: Int,
        currentId: Int,
    ): List<Long> = if (reuse && retainedId >= 0 && retainedId == currentId) KICK_DELAYS_MS else emptyList()
}
