package io.github.shaonialife.cardeck.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * 纯映射：Rust kind=nav 载荷（mask/delta/hat）→ Android 按键（打包 keyCode+metaState）。
 * BMW G11 NBT EVO 实车：旋钮旋转原先映射 DPAD_UP/DOWN，网格里按几何跳行/跳格；
 * 默认改为 TAB / Shift+TAB（焦点顺序遍历）。
 */
class HidNavigationTest {
    private val tab = HidNavigation.pack(KeyEvent.KEYCODE_TAB)
    private val shiftTab = HidNavigation.pack(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON)
    private val up = HidNavigation.pack(KeyEvent.KEYCODE_DPAD_UP)
    private val down = HidNavigation.pack(KeyEvent.KEYCODE_DPAD_DOWN)
    private val left = HidNavigation.pack(KeyEvent.KEYCODE_DPAD_LEFT)
    private val right = HidNavigation.pack(KeyEvent.KEYCODE_DPAD_RIGHT)
    private val center = HidNavigation.pack(KeyEvent.KEYCODE_DPAD_CENTER)
    private val back = HidNavigation.pack(KeyEvent.KEYCODE_BACK)

    @Before
    fun setUp() = HidNavigation.reset()

    @Test
    fun packRoundTrip() {
        assertEquals(KeyEvent.KEYCODE_TAB, HidNavigation.keyCodeOf(shiftTab))
        assertEquals(KeyEvent.META_SHIFT_ON, HidNavigation.metaStateOf(shiftTab))
        assertEquals(0, HidNavigation.metaStateOf(tab))
        // 无 meta 的打包值 = 原始 keyCode（旧调用方/日志兼容）
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, up)
    }

    @Test
    fun rotateTabModeDefault() {
        assertEquals(KnobRotateMode.TAB, KnobRotateMode.DEFAULT)
        assertEquals(listOf(tab), HidNavigation.handleRaw("k", 0, 1, null, KnobRotateMode.TAB))
        assertEquals(listOf(shiftTab, shiftTab), HidNavigation.handleRaw("k", 0, -2, null, KnobRotateMode.TAB))
    }

    @Test
    fun rotateIsCappedAtFiveSteps() {
        assertEquals(List(5) { tab }, HidNavigation.handleRaw("k", 0, 9, null, KnobRotateMode.TAB))
        assertEquals(List(5) { shiftTab }, HidNavigation.handleRaw("k", 0, -127, null, KnobRotateMode.TAB))
    }

    @Test
    fun rotateDpadModes() {
        assertEquals(listOf(down), HidNavigation.handleRaw("k", 0, 1, null, KnobRotateMode.DPAD_UD))
        assertEquals(listOf(up), HidNavigation.handleRaw("k", 0, -1, null, KnobRotateMode.DPAD_UD))
        assertEquals(listOf(right), HidNavigation.handleRaw("k", 0, 1, null, KnobRotateMode.DPAD_LR))
        assertEquals(listOf(left), HidNavigation.handleRaw("k", 0, -1, null, KnobRotateMode.DPAD_LR))
    }

    @Test
    fun zeroOrMissingDeltaDoesNothing() {
        assertEquals(emptyList<Int>(), HidNavigation.handleRaw("k", 0, 0, null, KnobRotateMode.TAB))
        assertEquals(emptyList<Int>(), HidNavigation.handleRaw("k", 0, null, null, KnobRotateMode.TAB))
    }

    @Test
    fun tiltAndPressStayDpadOnRisingEdge() {
        val mode = KnobRotateMode.TAB
        assertEquals(listOf(center), HidNavigation.handleRaw("k", 0x01, null, null, mode))
        // 按住不重复
        assertEquals(emptyList<Int>(), HidNavigation.handleRaw("k", 0x01, null, null, mode))
        assertEquals(emptyList<Int>(), HidNavigation.handleRaw("k", 0x00, null, null, mode))
        assertEquals(listOf(up), HidNavigation.handleRaw("k", 0x02, null, null, mode))
        assertEquals(listOf(down), HidNavigation.handleRaw("k", 0x04, null, null, mode))
        assertEquals(listOf(left), HidNavigation.handleRaw("k", 0x08, null, null, mode))
        assertEquals(listOf(right), HidNavigation.handleRaw("k", 0x10, null, null, mode))
        assertEquals(listOf(back), HidNavigation.handleRaw("k", 0x20, null, null, mode))
    }

    @Test
    fun hatUnaffectedByRotateMode() {
        assertEquals(listOf(right), HidNavigation.handleRaw("h", 0, null, 2, KnobRotateMode.TAB))
        assertEquals(emptyList<Int>(), HidNavigation.handleRaw("h", 0, null, 2, KnobRotateMode.TAB))
    }

    @Test
    fun parseMode() {
        assertEquals(KnobRotateMode.TAB, KnobRotateMode.parse("tab"))
        assertEquals(KnobRotateMode.DPAD_LR, KnobRotateMode.parse(" DPAD_LR "))
        assertEquals(KnobRotateMode.DPAD_UD, KnobRotateMode.parse("dpad_ud"))
        assertEquals(KnobRotateMode.DEFAULT, KnobRotateMode.parse(null))
        assertEquals(KnobRotateMode.DEFAULT, KnobRotateMode.parse(""))
        assertEquals(KnobRotateMode.DEFAULT, KnobRotateMode.parse("foo"))
    }

    @Test
    fun debugPropertyKey() {
        val props = mapOf("debug.cardeck.knob_rotate_mode" to "dpad_ud")
        assertEquals(KnobRotateMode.DPAD_UD, KnobRotateMode.fromProperties { props[it] })
        assertEquals(KnobRotateMode.DEFAULT, KnobRotateMode.fromProperties { null })
    }

    @Test
    fun names() {
        assertEquals("Tab", HidNavigation.nameOf(tab))
        assertEquals("Shift+Tab", HidNavigation.nameOf(shiftTab))
        assertEquals("上", HidNavigation.nameOf(up))
    }
}
