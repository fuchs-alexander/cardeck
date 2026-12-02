package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RustEventJsonTest {
    /** 2026-12-02 20:44:28 真车原文（event-reader FATAL，AirPlayLink.kt:2299 @10cbe8b）。 */
    private val crashRaw =
        "[{\"type\":\"modesChanged\",\"phoneCall\":false,\"speechActive\":true,\"screenBorrowed\":false," +
            "\"busy\":true,\"params\":{\"appStates\":[{\"appStateID\":2,\"entity\":0,\"speechMode\":}," +
            "{\"appStateID\":1,\"entity\":0,\"speechMode\":2},{\"appStateID\":3,\"entity\":0,\"speechMode\":}]," +
            "\"resources\":[]}}]"

    @Test
    fun crashStringIsInvalidForPlainParser() {
        val failed = runCatching { org.json.JSONArray(crashRaw) }.isFailure
        assertTrue(failed)
    }

    @Test
    fun repairFillsEmptyValuesWithNull() {
        assertEquals("{\"a\":null}", RustEventJson.repair("{\"a\":}"))
        assertEquals("{\"a\":null,\"b\":1}", RustEventJson.repair("{\"a\":,\"b\":1}"))
        assertEquals("{\"a\": null}", RustEventJson.repair("{\"a\": }"))
        assertEquals("[{\"a\":null}]", RustEventJson.repair("[{\"a\":}]"))
        // 数组空元素（同一序列化缺陷的数组形态）
        assertEquals("[1,null,2]", RustEventJson.repair("[1,,2]"))
        assertEquals("[1,null]", RustEventJson.repair("[1,]"))
        assertEquals("[null,1]", RustEventJson.repair("[,1]"))
    }

    @Test
    fun repairLeavesStringsAndValidJsonUntouched() {
        val valid = "{\"m\":\"a:}b:,c:]\",\"e\":\"q\\\":}\\\\\",\"x\":[],\"o\":{},\"n\":-1.5e3,\"t\":true}"
        assertEquals(valid, RustEventJson.repair(valid))
        assertEquals("[]", RustEventJson.repair("[]"))
        assertEquals("", RustEventJson.repair(""))
    }

    @Test
    fun parseArrayRepairsCrashStringAndKeepsSemantics() {
        val arr = RustEventJson.parseArray(crashRaw)
        val ev = arr.getJSONObject(0)
        assertEquals("modesChanged", ev.optString("type"))
        assertTrue(ev.optBoolean("speechActive"))
        assertFalse(ev.optBoolean("phoneCall"))
        val states = ev.getJSONObject("params").getJSONArray("appStates")
        assertEquals(3, states.length())
        assertTrue(states.getJSONObject(0).isNull("speechMode"))
        assertEquals(2, states.getJSONObject(1).optInt("speechMode"))
        assertTrue(states.getJSONObject(2).isNull("speechMode"))
    }

    @Test
    fun parseObjectRepairs() {
        val o = RustEventJson.parseObject("{\"type\":\"volume\",\"db\":}")
        assertEquals("volume", o.optString("type"))
        assertTrue(o.isNull("db"))
    }

    @Test
    fun validInputParsesDirectlyWithoutRepairPass() {
        var repaired = 0
        val arr = RustEventJson.parseArray("[{\"type\":\"reply\"}]") { repaired++ }
        assertEquals(1, arr.length())
        assertEquals(0, repaired)
        RustEventJson.parseArray(crashRaw) { repaired++ }
        assertEquals(1, repaired)
    }

    @Test
    fun decodeBatchSkipsUnparseableAndLogsTruncatedRaw() {
        val logs = mutableListOf<String>()
        val garbage = "[{\"type\":" + "x".repeat(500)
        val events = RustEventJson.decodeBatch(garbage) { logs += it }
        assertTrue(events.isEmpty())
        assertEquals(1, logs.size)
        assertTrue(logs[0].startsWith("EVENT: 事件解析失败——已跳过（"))
        assertTrue(logs[0].length < 400)
    }

    @Test
    fun decodeBatchRepairsAndLogsRepair() {
        val logs = mutableListOf<String>()
        val events = RustEventJson.decodeBatch(crashRaw) { logs += it }
        assertEquals(1, events.size)
        assertEquals("modesChanged", events[0].optString("type"))
        assertTrue(logs.single().startsWith("EVENT: 事件 JSON 含空值——已补 null"))
    }

    @Test
    fun decodeBatchValidIsSilentAndSkipsNonObjects() {
        val logs = mutableListOf<String>()
        val events = RustEventJson.decodeBatch("[{\"type\":\"reply\"},1,{\"type\":\"command\",\"body\":{}}]") { logs += it }
        assertEquals(listOf("reply", "command"), events.map { it.optString("type") })
        assertTrue(logs.isEmpty())
    }

    @Test
    fun guardedRunsOkAndSkipsFailures() {
        val logs = mutableListOf<String>()
        var ran = false
        var described = 0
        RustEventJson.guarded({
            described++
            "{}"
        }, { logs += it }) { ran = true }
        assertTrue(ran)
        assertEquals(0, described)
        RustEventJson.guarded({ "{\"type\":\"modesChanged\"}" }, { logs += it }) { throw IllegalStateException("boom") }
        assertTrue(logs.single().startsWith("EVENT: 事件解析失败——已跳过（IllegalStateException: boom"))
    }

    @Test(expected = java.io.IOException::class)
    fun guardedPropagatesIoExceptionForTeardown() {
        RustEventJson.guarded({ "{}" }, {}) { throw java.io.IOException("rust 通道错误") }
    }

    @Test
    fun guardedPropagatesErrors() {
        val e = OutOfMemoryError("x")
        val thrown = runCatching { RustEventJson.guarded({ "{}" }, {}) { throw e } }.exceptionOrNull()
        assertSame(e, thrown)
    }

    @Test
    fun clipShortensLongRaw() {
        assertEquals("abc", RustEventJson.clip("abc"))
        val c = RustEventJson.clip("y".repeat(1000))
        assertTrue(c.length <= 245)
        assertTrue(c.endsWith("…(1000 字符)"))
    }
}
