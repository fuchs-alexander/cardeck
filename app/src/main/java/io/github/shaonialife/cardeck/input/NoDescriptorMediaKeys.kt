package io.github.shaonialife.cardeck.input

import android.view.KeyEvent

/**
 * 无 HID 描述符的 1 字节位图媒体键（车型实测映射，**非协议语义**）。
 *
 * 宝马 G11 NBT EVO（2026-12-02 实测，logs/2026-12-02_10-32-48_8t）：`/info`
 * 回 `hidDevices=[]`，`setup.hidDescriptors` 为空；方向盘切歌仍经事件通道
 * `hidSendReport` 到达，报文 1 字节、**无 00 释放帧**，uuid 每会话变化。
 * Rust 无描述符兜底给出 `{"kind":"media","usages":[<字节值>]}`——那是位/下标值
 * 不是 Consumer Usage ID，`ConsumerKeys` 因此查不到（日志「未知(0x01)」）。
 * 用户实车确认：`01` = 下一首、`02` = 上一首。
 *
 * 只在「该 uuid 无描述符 + 报文恰 1 字节」时生效；有描述符一律走原路径。
 * 其它位（含 01|02 同时置位）不猜，调用方记日志后交回原路径。播放/暂停字节未测。
 */
object NoDescriptorMediaKeys {
    sealed interface Decision {
        /** 不适用（有描述符或非 1 字节报文）→ 走原 usages 路径。 */
        data object NotApplicable : Decision

        /** 全零：释放帧（该车机实测不发；收到也忽略，绝不发键）。 */
        data object Release : Decision

        /** 已确认的位 → 一次完整按键（DOWN+UP）。 */
        data class Key(
            val keyCode: Int,
            val name: String,
            val bits: Int,
        ) : Decision

        /** 未确认的位图值：不按位图猜键；调用方记日志后交回原 usages 路径。 */
        data class Unknown(
            val bits: Int,
        ) : Decision
    }

    fun classify(
        descriptor: ByteArray?,
        report: ByteArray,
    ): Decision {
        if (descriptor != null && descriptor.isNotEmpty()) return Decision.NotApplicable
        if (report.size != 1) return Decision.NotApplicable
        return when (val bits = report[0].toInt() and 0xFF) {
            0x00 -> Decision.Release
            0x01 -> Decision.Key(KeyEvent.KEYCODE_MEDIA_NEXT, "下一首", bits)
            0x02 -> Decision.Key(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "上一首", bits)
            else -> Decision.Unknown(bits)
        }
    }

    /**
     * 只丢弃**同一 uuid 同一报文**在 [windowMs] 内的重复（防车机重发导致连跳两首）；
     * 实测真实按键间隔 ≥ 0.9 s，不受影响。非线程安全——事件通道回调单线程调用。
     */
    class Debouncer(
        private val windowMs: Long = 40L,
    ) {
        private var lastUuid: String? = null
        private var lastBits = -1
        private var lastAt = Long.MIN_VALUE

        fun accept(
            uuid: String?,
            bits: Int,
            nowMs: Long,
        ): Boolean {
            val duplicate =
                uuid == lastUuid && bits == lastBits && lastAt != Long.MIN_VALUE && nowMs - lastAt < windowMs
            if (duplicate) return false
            // 只在接受时更新：重复帧不延长窗口
            lastUuid = uuid
            lastBits = bits
            lastAt = nowMs
            return true
        }
    }
}
