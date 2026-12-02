package io.github.shaonialife.cardeck.input

import android.view.KeyEvent
import io.github.shaonialife.cardeck.input.NoDescriptorMediaKeys.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 无描述符 1 字节位图媒体键（宝马 G11 NBT EVO 实测 2026-12-02：/info hidDevices=[]，
 * 方向盘 01 = 下一首、02 = 上一首，无 00 释放报文）。
 */
class NoDescriptorMediaKeysTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun bit0IsNext() {
        assertEquals(
            Decision.Key(KeyEvent.KEYCODE_MEDIA_NEXT, "下一首", 0x01),
            NoDescriptorMediaKeys.classify(null, b(0x01)),
        )
    }

    @Test
    fun bit1IsPrevious() {
        assertEquals(
            Decision.Key(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "上一首", 0x02),
            NoDescriptorMediaKeys.classify(null, b(0x02)),
        )
    }

    @Test
    fun emptyDescriptorCountsAsMissing() {
        assertEquals(
            KeyEvent.KEYCODE_MEDIA_NEXT,
            (NoDescriptorMediaKeys.classify(ByteArray(0), b(0x01)) as Decision.Key).keyCode,
        )
    }

    @Test
    fun zeroIsReleaseAndIgnored() {
        assertEquals(Decision.Release, NoDescriptorMediaKeys.classify(null, b(0x00)))
    }

    @Test
    fun otherBitsAreNotGuessed() {
        assertEquals(Decision.Unknown(0x04), NoDescriptorMediaKeys.classify(null, b(0x04)))
        assertEquals(Decision.Unknown(0x80), NoDescriptorMediaKeys.classify(null, b(0x80)))
        // 两位同时置位：不猜（未实测），不发键
        assertEquals(Decision.Unknown(0x03), NoDescriptorMediaKeys.classify(null, b(0x03)))
    }

    @Test
    fun withDescriptorKeepsOldPath() {
        val desc = b(0x05, 0x0c, 0x09, 0x01)
        assertEquals(Decision.NotApplicable, NoDescriptorMediaKeys.classify(desc, b(0x01)))
        assertEquals(Decision.NotApplicable, NoDescriptorMediaKeys.classify(desc, b(0x02)))
    }

    @Test
    fun multiByteReportsKeepOldPath() {
        assertEquals(Decision.NotApplicable, NoDescriptorMediaKeys.classify(null, b(0x01, 0x00)))
        assertEquals(Decision.NotApplicable, NoDescriptorMediaKeys.classify(null, ByteArray(0)))
        assertEquals(
            Decision.NotApplicable,
            NoDescriptorMediaKeys.classify(null, b(0x01, 0x5B, 0x01, 0xD4, 0x01)),
        )
    }

    @Test
    fun debounceOnlyDropsSameReportWithinWindow() {
        val d = NoDescriptorMediaKeys.Debouncer(windowMs = 40)
        assertTrue(d.accept("u", 0x01, 1000))
        assertFalse(d.accept("u", 0x01, 1010)) // 同报文 10ms 内重复
        assertTrue(d.accept("u", 0x02, 1015)) // 不同键不受影响
        assertTrue(d.accept("u", 0x01, 1100)) // 窗口外再按一次
        assertTrue(d.accept("v", 0x01, 1101)) // 其它 uuid 独立
    }

    @Test
    fun realPressSequenceFromLogAllAccepted() {
        // 2026-12-02 10:16:59.923 … 10:17:08.485 实测间隔（全部为真实按键）
        val d = NoDescriptorMediaKeys.Debouncer(windowMs = 40)
        val seq = listOf(0L to 1, 2200L to 2, 4988L to 1, 5910L to 2, 7351L to 1, 8562L to 2)
        seq.forEach { (t, v) -> assertTrue(d.accept("e6443909", v, t)) }
    }
}
