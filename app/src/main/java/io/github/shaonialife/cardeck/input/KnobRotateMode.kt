package io.github.shaonialife.cardeck.input

import io.github.shaonialife.cardeck.BuildConfig

/**
 * 旋钮「旋转」映射到哪种按键（四向拨动/按下不受影响，始终 DPAD/CENTER）。
 *
 * - [TAB]：顺时针 TAB、逆时针 Shift+TAB → 按焦点顺序逐个遍历（默认）。
 *   2026-11-28 BMW G11 NBT EVO 实车：旧映射 DPAD_UP/DOWN 在横向网格里按几何
 *   找「下一行」，旋钮一格会跳行/跳过同排单元。FocusFinder 的 FORWARD/BACKWARD
 *   按行优先排序，等同 CarPlay「旋钮=上一个/下一个」语义。
 * - [DPAD_UD]：旧行为（顺时针 DOWN / 逆时针 UP）。
 * - [DPAD_LR]：顺时针 RIGHT / 逆时针 LEFT。
 *
 * 仅 debug 包可经 `adb shell setprop debug.cardeck.knob_rotate_mode tab|dpad_lr|dpad_ud`
 * 切换（下次会话生效）；release 固定 [DEFAULT]。
 */
enum class KnobRotateMode {
    TAB,
    DPAD_LR,
    DPAD_UD,
    ;

    companion object {
        val DEFAULT = TAB
        const val PROPERTY = "debug.cardeck.knob_rotate_mode"

        fun parse(value: String?): KnobRotateMode =
            when (value?.trim()?.lowercase()) {
                "tab" -> TAB
                "dpad_lr" -> DPAD_LR
                "dpad_ud" -> DPAD_UD
                else -> DEFAULT
            }

        fun fromProperties(get: (String) -> String?): KnobRotateMode = parse(get(PROPERTY))

        /** debug 包读系统属性（反射 SystemProperties，同 DebugVideoSettings）；release 恒为默认。 */
        fun read(): KnobRotateMode {
            if (!BuildConfig.DEBUG) return DEFAULT
            val getter =
                runCatching {
                    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                }.getOrNull()
            return fromProperties { runCatching { getter?.invoke(null, it) as? String }.getOrNull() }
        }
    }
}
