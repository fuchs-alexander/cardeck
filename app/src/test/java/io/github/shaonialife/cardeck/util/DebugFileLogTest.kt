package io.github.shaonialife.cardeck.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 日志「本次启动」切片：导出默认只给当前会话，历史轮次不能混进来。
 * 边界来自真实场景——旧版本文件没有标记、标记多次出现、文件刚被 2MB 截断。
 */
class DebugFileLogTest {
    @Test
    fun keepsOnlyContentAfterLastMarker() {
        val text =
            "old line 1\n" +
                "old line 2\n" +
                "[12:00:00.000] ${DebugFileLog.SESSION_MARKER}\n" +
                "previous run line\n" +
                "[13:00:00.000] ${DebugFileLog.SESSION_MARKER}\n" +
                "current line A\ncurrent line B\n"

        val slice = DebugFileLog.currentSessionSlice(text)

        assertTrue(slice.contains("current line A"))
        assertTrue(slice.contains("current line B"))
        // 上一轮与更早的内容都不能出现（标记本身也不该留在正文里）
        assertTrue(!slice.contains("previous run line"))
        assertTrue(!slice.contains("old line 1"))
        assertTrue(!slice.contains(DebugFileLog.SESSION_MARKER))
    }

    @Test
    fun fallsBackToWholeTextWithoutMarker() {
        val text = "line 1\nline 2\n"
        assertEquals(text, DebugFileLog.currentSessionSlice(text))
    }

    @Test
    fun emptyFileStaysEmpty() {
        assertEquals("", DebugFileLog.currentSessionSlice(""))
    }

    @Test
    fun markerAsLastLineYieldsEmptySlice() {
        // 刚写标记、还没有其它日志：切片为空，导出层会退回界面缓冲
        val text = "[13:00:00.000] ${DebugFileLog.SESSION_MARKER}\n"
        assertEquals("\n", DebugFileLog.currentSessionSlice(text))
    }

    // ---- 轮转：超限改名为 .1，而不是删除（2026-12-02 一次行车的诊断行被 2MB 删除吞掉） ----

    @get:Rule
    val tmp = TemporaryFolder()

    private fun mainFile(dir: File) = File(dir, DebugFileLog.FILE_NAME)

    private fun rotatedFile(dir: File) = File(dir, DebugFileLog.ROTATED_FILE_NAME)

    @Test
    fun belowLimitAppendsWithoutRotation() {
        val dir = tmp.newFolder()
        DebugFileLog.appendTo(dir, "a", 0L, limitBytes = 1_000)
        DebugFileLog.appendTo(dir, "b", 0L, limitBytes = 1_000)
        assertFalse(rotatedFile(dir).exists())
        val text = mainFile(dir).readText()
        assertTrue(text.contains("] a\n"))
        assertTrue(text.contains("] b\n"))
        assertFalse(text.contains(DebugFileLog.ROTATION_MARKER))
    }

    @Test
    fun exceedingLimitRenamesToDotOneAndStartsWithRotationMarker() {
        val dir = tmp.newFolder()
        val old = "x".repeat(200) + " OLD-DIAG-LINE"
        DebugFileLog.appendTo(dir, DebugFileLog.SESSION_MARKER, 0L, limitBytes = 100)
        DebugFileLog.appendTo(dir, old, 0L, limitBytes = 100)
        val before = mainFile(dir).readText()

        DebugFileLog.appendTo(dir, "NEW-LINE", 0L, limitBytes = 100)

        // 旧内容原样保留在 .1
        assertEquals(before, rotatedFile(dir).readText())
        val fresh = mainFile(dir).readText()
        assertTrue(fresh.lines().first().endsWith(DebugFileLog.ROTATION_MARKER))
        assertTrue(fresh.contains("] NEW-LINE\n"))
        // 轮转不得伪装成进程启动
        assertFalse(fresh.contains(DebugFileLog.SESSION_MARKER))
        assertFalse(fresh.contains("OLD-DIAG-LINE"))
    }

    @Test
    fun secondRotationReplacesDotOne() {
        val dir = tmp.newFolder()
        DebugFileLog.appendTo(dir, "FIRST-" + "x".repeat(200), 0L, limitBytes = 100)
        DebugFileLog.appendTo(dir, "SECOND-" + "y".repeat(200), 0L, limitBytes = 100)
        assertTrue(rotatedFile(dir).readText().contains("FIRST-"))
        DebugFileLog.appendTo(dir, "THIRD", 0L, limitBytes = 100)

        val dotOne = rotatedFile(dir).readText()
        assertTrue(dotOne.contains("SECOND-"))
        assertFalse(dotOne.contains("FIRST-"))
        assertTrue(mainFile(dir).readText().contains("] THIRD\n"))
        assertEquals(2, dir.listFiles()!!.size)
    }

    @Test
    fun sessionMarkerOnlyFromRealStart() {
        val dir = tmp.newFolder()
        repeat(20) { DebugFileLog.appendTo(dir, "line $it " + "z".repeat(50), 0L, limitBytes = 200) }
        val all = rotatedFile(dir).readText() + mainFile(dir).readText()
        assertFalse(all.contains(DebugFileLog.SESSION_MARKER))
        assertTrue(all.contains(DebugFileLog.ROTATION_MARKER))
    }

    @Test
    fun readSpansRotationForCurrentSessionAndAll() {
        val dir = tmp.newFolder()
        DebugFileLog.appendTo(dir, "PREV-RUN", 0L, limitBytes = 300)
        DebugFileLog.appendTo(dir, DebugFileLog.SESSION_MARKER, 0L, limitBytes = 300)
        DebugFileLog.appendTo(dir, "SESSION-EARLY " + "e".repeat(300), 0L, limitBytes = 300)
        DebugFileLog.appendTo(dir, "SESSION-LATE", 0L, limitBytes = 300)
        assertTrue(rotatedFile(dir).readText().contains("SESSION-EARLY"))

        val current = DebugFileLog.readFrom(dir, currentSessionOnly = true)!!
        // 本次启动的前半段在 .1 里，也必须导出
        assertTrue(current.contains("SESSION-EARLY"))
        assertTrue(current.contains("SESSION-LATE"))
        assertFalse(current.contains("PREV-RUN"))

        val all = DebugFileLog.readFrom(dir, currentSessionOnly = false)!!
        assertTrue(all.indexOf("PREV-RUN") < all.indexOf("SESSION-LATE"))
    }

    @Test
    fun readWithoutAnyFileIsNull() {
        assertEquals(null, DebugFileLog.readFrom(tmp.newFolder(), currentSessionOnly = false))
    }
}
