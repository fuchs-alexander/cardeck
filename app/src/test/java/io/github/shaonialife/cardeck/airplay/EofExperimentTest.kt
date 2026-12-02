package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class EofExperimentTest {
    private fun hex(s: String): ByteArray =
        s
            .trim()
            .split(Regex("\\s+"))
            .map { it.toInt(16).toByte() }
            .toByteArray()

    private fun settings(vararg kv: Pair<String, String?>): EofExpSettings {
        val map = kv.toMap()
        return EofExpSettings.fromProperties { map[it] }
    }

    // ---- 模式解析 ----

    @Test
    fun defaultsAreOffWith3sTimeoutAndWindowedTrace() {
        val s = settings()
        assertEquals(MediaDeferMode.OFF, s.mode)
        assertEquals(3_000L, s.timeoutMs)
        assertEquals(IapTraceMode.WINDOW, s.iapTrace)
    }

    @Test
    fun modeValuesParse() {
        assertEquals(MediaDeferMode.ALL, settings("debug.cardeck.defer_media_until_plan" to "1").mode)
        assertEquals(MediaDeferMode.AUDIO_ONLY, settings("debug.cardeck.defer_media_until_plan" to " 2 ").mode)
        assertEquals(MediaDeferMode.OFF, settings("debug.cardeck.defer_media_until_plan" to "0").mode)
        assertEquals(MediaDeferMode.OFF, settings("debug.cardeck.defer_media_until_plan" to "yes").mode)
        assertEquals(MediaDeferMode.OFF, settings("debug.cardeck.defer_media_until_plan" to "").mode)
    }

    @Test
    fun timeoutIsClampedAndInvalidFallsBack() {
        assertEquals(6_000L, settings("debug.cardeck.defer_media_timeout_ms" to "6000").timeoutMs)
        assertEquals(3_000L, settings("debug.cardeck.defer_media_timeout_ms" to "abc").timeoutMs)
        assertEquals(3_000L, settings("debug.cardeck.defer_media_timeout_ms" to "-5").timeoutMs)
        assertEquals(EofExpSettings.MAX_TIMEOUT_MS, settings("debug.cardeck.defer_media_timeout_ms" to "999999").timeoutMs)
        assertEquals(0L, settings("debug.cardeck.defer_media_timeout_ms" to "0").timeoutMs)
    }

    @Test
    fun iapTraceParses() {
        assertEquals(IapTraceMode.ALL, settings("debug.cardeck.iap_trace" to "1").iapTrace)
        assertEquals(IapTraceMode.OFF, settings("debug.cardeck.iap_trace" to "0").iapTrace)
        assertEquals(IapTraceMode.WINDOW, settings("debug.cardeck.iap_trace" to "x").iapTrace)
    }

    @Test
    fun releaseDefaultIsOff() {
        val s = EofExpSettings.DISABLED
        assertEquals(MediaDeferMode.OFF, s.mode)
        assertEquals(IapTraceMode.OFF, s.iapTrace)
        assertFalse(s.active)
        assertTrue(settings().active)
    }

    @Test
    fun traceWindowGating() {
        assertTrue(IapTraceMode.WINDOW.shouldLog(29_999))
        assertFalse(IapTraceMode.WINDOW.shouldLog(30_001))
        assertTrue(IapTraceMode.ALL.shouldLog(500_000))
        assertFalse(IapTraceMode.OFF.shouldLog(0))
    }

    // ---- iAP2 帧解析（真车 2026-12-02 日志字节） ----

    @Test
    fun parsesDetectMarker() {
        val frames = Iap2FrameParser.parse(hex("ff 55 02 00 ee 10"))
        assertEquals(1, frames.size)
        assertEquals(Iap2FrameParser.Kind.MARKER, frames[0].kind)
        assertEquals("marker", frames[0].describe())
    }

    @Test
    fun parsesControlSessionMessageId() {
        // main_debug 10:16:20.723 tx 16B → 1D00 StartIdentification
        val frames = Iap2FrameParser.parse(hex("ff 5a 00 10 40 b5 64 01 3d 40 40 00 06 1d 00 5d"))
        assertEquals(1, frames.size)
        val f = frames[0]
        assertEquals(Iap2FrameParser.Kind.LINK, f.kind)
        assertEquals(0x40, f.control)
        assertEquals(0xb5, f.seq)
        assertEquals(0x64, f.ack)
        assertEquals(1, f.session)
        assertEquals(16, f.length)
        assertEquals(0x1d00, f.msgId)
        assertEquals("1d00", f.describe())
    }

    @Test
    fun parsesTwoConcatenatedFrames() {
        // 10:16:21.358 tx 32B = 1D02 + AA00
        val frames =
            Iap2FrameParser.parse(
                hex("ff 5a 00 10 40 b6 65 01 3b 40 40 00 06 1d 02 5b ff 5a 00 10 40 b7 65 01 3a 40 40 00 06 aa 00 d0"),
            )
        assertEquals(listOf(0x1d02, 0xaa00), frames.map { it.msgId })
    }

    @Test
    fun parsesAckOnlyAndSyn() {
        val ack = Iap2FrameParser.parse(hex("ff 5a 00 09 40 b7 65 00 42")).single()
        assertNull(ack.msgId)
        assertEquals("ack", ack.describe())
        val syn =
            Iap2FrameParser
                .parse(
                    hex("ff 5a 00 1d c0 b4 64 00 b2 01 7f ff ff 07 d0 00 16 1e 05 01 00 02 02 01 01 03 02 01 65"),
                ).single()
        assertNull(syn.msgId)
        assertEquals("syn", syn.describe())
    }

    @Test
    fun parsesAuthChallengeFrameEvenIfTruncated() {
        // 10:16:22.382 tx 40B（AA02，日志里 hex 被截断——帧头仍可识别）
        val f =
            Iap2FrameParser
                .parse(
                    hex(
                        "ff 5a 00 28 40 b8 66 01 20 40 40 00 1e aa 02 00 18 00 00 0e 93 99 8a 96 0e 06 02 84 4e 6b fd 0a 9f 53 0f ba 87 9f f3 16",
                    ),
                ).single()
        assertEquals(0xaa02, f.msgId)
        assertEquals(40, f.length)
    }

    @Test
    fun continuationFragmentHasNoMsgId() {
        val f = Iap2FrameParser.parse(hex("ff 5a 00 0e 40 10 20 01 00 aa bb cc dd 00")).single()
        assertNull(f.msgId)
        assertEquals("s1-cont", f.describe())
    }

    @Test
    fun garbageYieldsUnknown() {
        val frames = Iap2FrameParser.parse(hex("01 02 03"))
        assertEquals(Iap2FrameParser.Kind.UNKNOWN, frames.single().kind)
        assertEquals(0, Iap2FrameParser.parse(ByteArray(0)).size)
    }

    @Test
    fun sessionMessageIdFromMirroredFrame() {
        assertEquals(0xaa03, Iap2FrameParser.sessionMessageId(hex("40 40 00 06 aa 03")))
        assertNull(Iap2FrameParser.sessionMessageId(hex("40 41 00 06 aa 03")))
        assertNull(Iap2FrameParser.sessionMessageId(hex("40 40 00")))
    }

    // ---- 媒体闸门 ----

    @Test
    fun gateOpensOnSignalAndKeepsFirstReason() {
        val gate = MediaPlanGate()
        gate.signal("aa03")
        gate.signal("closed")
        val r = gate.await(5_000)
        assertFalse(r.timedOut)
        assertEquals("aa03", r.reason)
        assertTrue(r.waitedMs < 1_000)
    }

    @Test
    fun gateTimesOut() {
        val gate = MediaPlanGate()
        val r = gate.await(50)
        assertTrue(r.timedOut)
        assertEquals("timeout", r.reason)
        assertTrue(r.waitedMs >= 40)
    }

    @Test
    fun zeroTimeoutReturnsImmediately() {
        val r = MediaPlanGate().await(0)
        assertTrue(r.timedOut)
    }

    @Test
    fun gateWakesWaiterFromOtherThread() {
        val gate = MediaPlanGate()
        val result = AtomicReference<MediaPlanGate.Result>()
        val done = CountDownLatch(1)
        Thread {
            result.set(gate.await(10_000))
            done.countDown()
        }.start()
        Thread.sleep(50)
        gate.signal("aa03")
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals("aa03", result.get().reason)
        assertFalse(result.get().timedOut)
    }

    // ---- 轮次汇总 ----

    @Test
    fun roundSummaryFormatsRelativeTimes() {
        var now = 1_000L
        val round = EofRound(MediaDeferMode.ALL) { now }
        now = 2_250
        round.markRecord()
        now = 5_454
        round.noteRx(0x1d01, 258)
        round.noteRx(0xaa03, 132)
        now = 5_460
        round.markEncoder()
        now = 6_000
        round.markAudio()
        round.noteRx(0xaa03, 132) // 重复不改 plan
        now = 11_050
        round.markEof()
        assertEquals(4.454, round.planSecs()!!, 1e-9)
        assertEquals(
            "EOFEXP: mode=1 wave=4.454s plan=4.454s record=1.250s enc=4.460s audio=5.000s eof=10.050s " +
                "answer=0 iap_rx=[1d01:258,aa03:132,aa03:132]",
            round.summary(),
        )
    }

    @Test
    fun roundSummaryIncludesControlFlushFields() {
        val stats = CtrlDrainStats()
        stats.note("iap")
        val round = EofRound(MediaDeferMode.OFF, ctrl = { "poll=50ms flush=1 " + stats.summary() }) { 0L }
        assertEquals(
            "EOFEXP: mode=0 wave=- plan=- record=- enc=- audio=- eof=- answer=0 " +
                "poll=50ms flush=1 drains=[iap:1] iap_rx=[]",
            round.summary(),
        )
    }

    @Test
    fun roundSummaryMarksMissing() {
        val round = EofRound(MediaDeferMode.OFF) { 0L }
        assertEquals(
            "EOFEXP: mode=0 wave=- plan=- record=- enc=- audio=- eof=- answer=0 iap_rx=[]",
            round.summary(),
        )
    }

    @Test
    fun roundRxListIsBounded() {
        val round = EofRound(MediaDeferMode.OFF) { 0L }
        repeat(200) { round.noteRx(0xfffb, 60) }
        assertTrue(round.summary().endsWith("…+${200 - EofRound.MAX_RX}]"))
    }

    @Test
    fun firstMarkWins() {
        var now = 0L
        val round = EofRound(MediaDeferMode.OFF) { now }
        now = 1_000
        round.markEncoder()
        now = 9_000
        round.markEncoder()
        assertEquals(1.0, round.encSecs()!!, 1e-9)
    }
}
