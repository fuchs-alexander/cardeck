package io.github.shaonialife.cardeck.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReusedDisplayRedrawTest {
    @Test
    fun reusedDisplayGetsKicks() {
        assertEquals(listOf(0L, 300L, 1_000L), ReusedDisplayRedraw.kickDelays(reuse = true, retainedId = 88, currentId = 88))
    }

    @Test
    fun freshSessionGetsNoKicks() {
        assertTrue(ReusedDisplayRedraw.kickDelays(reuse = false, retainedId = -1, currentId = 88).isEmpty())
        assertTrue(ReusedDisplayRedraw.kickDelays(reuse = false, retainedId = 88, currentId = 88).isEmpty())
    }

    @Test
    fun reuseFallbackToNewDisplayGetsNoKicks() {
        // 保留屏接 surface 失败 → 回退新建（新 id）：Activity 会首次绘制，无需补帧
        assertTrue(ReusedDisplayRedraw.kickDelays(reuse = true, retainedId = 88, currentId = 91).isEmpty())
    }

    @Test
    fun invalidRetainedIdGetsNoKicks() {
        assertTrue(ReusedDisplayRedraw.kickDelays(reuse = true, retainedId = -1, currentId = -1).isEmpty())
    }
}
