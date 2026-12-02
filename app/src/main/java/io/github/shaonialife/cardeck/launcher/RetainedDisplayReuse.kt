package io.github.shaonialife.cardeck.launcher

/**
 * 保留屏复用的逐屏策略（纯逻辑，单测钉死）。
 *
 * **dock 屏不复用、每轮重建**（2026-12-02 G11「复用后左侧 dock 全黑」定谳，
 * logs/2026-12-02_20-23_8t-dock-black/sf-203304.txt）：
 *  - 复用后 SurfaceFlinger 里 CarPlayDock 虚拟屏 `powerMode=Off`、`isEnabled=false`、
 *    0 个输出层——SF 根本不往它的 surface 合成，DockActivity 出再多帧也到不了合成器；
 *    同时 CarPlayApp/Map 为 On，DisplayManager 侧三屏都是 state ON。
 *  - 三屏唯一的电源史差异：dock 在电源组 0 仍 Dozing 时第一个建（CarDeck:vd 唤醒在
 *    它之后），VirtualDisplayAdapter 先请求 power mode 0（OFF）、几百 ms 后才 2（ON）；
 *    App/Map 首个请求即 ON（logcat：`Requesting power mode for display CarPlayDock to 0`）。
 *  - 复用经 setDisplaySurface 换 surface 时 SF 会重建该虚拟屏的 DisplayDevice，
 *    推测按首个电源请求（OFF）初始化；DM 认为状态未变（ON→ON）不再下发——dock 永远 Off。
 *    （SF 内部机制为推断；Off 状态本身由 dumpsys SurfaceFlinger 实测）。
 *
 * dock 屏只承载自有 DockActivity（无用户状态、无第三方任务），重建代价 = 一次
 * Activity 冷启动；应用屏/地图屏/固定屏的复用价值（应用原样存活）不受影响。
 */
internal object RetainedDisplayReuse {
    const val SLOT_DOCK = 0
    const val SLOT_APP = 1
    const val SLOT_MAP = 2
    const val SLOT_PINNED = 3

    /** 该槽位的保留屏是否允许复用（换 surface 接回）。 */
    fun reuseSlot(slot: Int): Boolean = slot != SLOT_DOCK

    /** 本轮是否需要「先移除旧 dock 任务、释放旧 dock 屏、再新建」。 */
    fun rebuildDock(
        reuse: Boolean,
        retainedDockId: Int,
    ): Boolean = reuse && retainedDockId >= 0
}
