package io.github.shaonialife.cardeck.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** [fitToWidthPx]：按参考字号下的实测宽度线性换算到可用宽度，再夹在 [min, max]。 */
class DockTextFitTest {
    @Test
    fun scalesUpToFillAvailableWidth() {
        // 参考 10px 时宽 40px，可用 80px → 约 20px（留 2% 余量防截断）
        assertEquals(19.6f, fitToWidthPx(40f, 10f, 80, 5f, 100f), 0.01f)
    }

    @Test
    fun shrinksWhenTooWide() {
        assertEquals(9.8f, fitToWidthPx(100f, 20f, 50, 5f, 100f), 0.01f)
    }

    @Test
    fun clampedToMaxAndMin() {
        assertEquals(30f, fitToWidthPx(10f, 10f, 500, 5f, 30f), 0.01f)
        assertEquals(8f, fitToWidthPx(1000f, 10f, 10, 8f, 30f), 0.01f)
    }

    @Test
    fun degenerateInputKeepsReference() {
        assertEquals(10f, fitToWidthPx(0f, 10f, 80, 5f, 100f), 0.01f)
        assertEquals(10f, fitToWidthPx(40f, 10f, 0, 5f, 100f), 0.01f)
    }
}
