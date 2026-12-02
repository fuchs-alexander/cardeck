package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class AnswerCommExperimentTest {
    private fun hex(s: String): ByteArray =
        s
            .replace(" ", "")
            .chunked(2)
            .map { it.toInt(16).toByte() }
            .toByteArray()

    private fun settings(vararg kv: Pair<String, String?>): EofExpSettings {
        val map = kv.toMap()
        return EofExpSettings.fromProperties { map[it] }
    }

    /** 收集投递的任务，测试里手动跑——证明回调线程上不发送。 */
    private class QueueExecutor : Executor {
        val tasks = ArrayList<Runnable>()

        override fun execute(command: Runnable) {
            tasks += command
        }

        fun runAll() {
            val copy = tasks.toList()
            tasks.clear()
            copy.forEach { it.run() }
        }
    }

    private class Harness(
        mode: AnswerCommMode,
        var sendResult: Int? = 1,
    ) {
        val executor = QueueExecutor()
        val sent = ArrayList<ByteArray>()
        val sendThreads = ArrayList<String>()
        val logs = ArrayList<String>()
        val noted = ArrayList<Pair<Int, Int?>>()
        var diagnostics = 0
        val responder =
            AnswerCommResponder(
                mode = mode,
                executor = executor,
                send = { bytes ->
                    sent += bytes
                    sendThreads += Thread.currentThread().name
                    sendResult
                },
                log = { logs += it },
                sinceMs = { 6_557L },
                onSent = { id, rc -> noted += id to rc },
                afterFirstSend = { diagnostics++ },
            )
    }

    // ---- 模式解析 ----

    @Test
    fun answerCommDefaultsToOff() {
        assertEquals(AnswerCommMode.OFF, settings().answerComm)
        assertEquals(AnswerCommMode.OFF, EofExpSettings.DISABLED.answerComm)
        assertFalse(AnswerCommMode.OFF.enabled)
    }

    @Test
    fun answerCommParsesAllModesAndRejectsJunk() {
        assertEquals(AnswerCommMode.BOTH, settings("debug.cardeck.answer_comm" to "1").answerComm)
        assertEquals(AnswerCommMode.CALL_STATE_ONLY, settings("debug.cardeck.answer_comm" to " 2 ").answerComm)
        assertEquals(AnswerCommMode.COMMUNICATIONS_ONLY, settings("debug.cardeck.answer_comm" to "3").answerComm)
        assertEquals(AnswerCommMode.OFF, settings("debug.cardeck.answer_comm" to "0").answerComm)
        assertEquals(AnswerCommMode.OFF, settings("debug.cardeck.answer_comm" to "4").answerComm)
        assertEquals(AnswerCommMode.OFF, settings("debug.cardeck.answer_comm" to "yes").answerComm)
        assertEquals(AnswerCommMode.OFF, settings("debug.cardeck.answer_comm" to "").answerComm)
    }

    @Test
    fun answerMappingPerMode() {
        assertEquals(0x4155, AnswerCommMode.BOTH.answerFor(0x4154))
        assertEquals(0x4158, AnswerCommMode.BOTH.answerFor(0x4157))
        assertEquals(0x4155, AnswerCommMode.CALL_STATE_ONLY.answerFor(0x4154))
        assertNull(AnswerCommMode.CALL_STATE_ONLY.answerFor(0x4157))
        assertNull(AnswerCommMode.COMMUNICATIONS_ONLY.answerFor(0x4154))
        assertEquals(0x4158, AnswerCommMode.COMMUNICATIONS_ONLY.answerFor(0x4157))
        for (id in listOf(0x4154, 0x4157, 0x5000, 0x10DA, 0xFFFB, -3)) assertNull(AnswerCommMode.OFF.answerFor(id))
        assertNull(AnswerCommMode.BOTH.answerFor(0x5000))
    }

    // ---- 帧构造（字节级）----

    @Test
    fun callStateUpdateIsByteExactLegacyFrame() {
        assertArrayEquals(hex("40 40 00 0B 41 55 00 05 00 02 00"), CommAnswerFrames.callStateUpdateIdle())
    }

    @Test
    fun communicationsUpdateEqualsLegacyCaptureWithEmptyCarrierName() {
        // 旧常量 MIB3_COMMUNICATIONS_UPDATE_IDLE（c9f33db^），运营商名「无SIM卡」
        val legacy =
            hex(
                "404000644158000500000100050001060005000200000e0004e697a053494de58da1" +
                    "00000500050100050006010005000700000500080000050009000005000a000005" +
                    "000b000005000c010005000d000005000e000005000f0000050010000005001100",
            )
        assertEquals(0x64, legacy.size)
        val expected =
            hex("40 40 00 5B 41 58") +
                legacy.copyOfRange(6, 21) + // 参数 0..2
                hex("00 05 00 04 00") + // 运营商名 = 空串（仅 NUL）
                legacy.copyOfRange(35, legacy.size) // 参数 5..17
        assertArrayEquals(expected, CommAnswerFrames.communicationsUpdateIdle())
    }

    @Test
    fun communicationsUpdateLengthFieldAndParamsAreConsistentAndAscii() {
        val frame = CommAnswerFrames.communicationsUpdateIdle()
        assertEquals(frame.size, ((frame[2].toInt() and 0xFF) shl 8) or (frame[3].toInt() and 0xFF))
        assertEquals(0x4158, Iap2FrameParser.sessionMessageId(frame))
        // 参数 TLV 走满整帧，且全部单字节数据（无中文/非 ASCII）
        var off = 6
        val ids = ArrayList<Int>()
        while (off < frame.size) {
            val len = ((frame[off].toInt() and 0xFF) shl 8) or (frame[off + 1].toInt() and 0xFF)
            assertEquals(5, len)
            ids += ((frame[off + 2].toInt() and 0xFF) shl 8) or (frame[off + 3].toInt() and 0xFF)
            off += len
        }
        assertEquals(frame.size, off)
        assertEquals((0..17).filter { it != 3 }, ids)
        assertTrue(frame.none { (it.toInt() and 0xFF) >= 0x80 })
    }

    @Test
    fun messageBuilderLengthIncludesHeader() {
        val m = CommAnswerFrames.message(0x1234, CommAnswerFrames.param(7, byteArrayOf(1, 2, 3)))
        assertArrayEquals(hex("40 40 00 0D 12 34 00 07 00 07 01 02 03"), m)
        assertArrayEquals(hex("40 40 00 06 ab cd"), CommAnswerFrames.message(0xABCD))
    }

    // ---- 应答器 ----

    @Test
    fun responderNeverSendsOnCallbackThreadOnlyPosts() {
        val h = Harness(AnswerCommMode.BOTH)
        assertTrue(h.responder.onSessionMessage(0x4154))
        assertTrue(h.sent.isEmpty()) // 回调线程上未发
        assertEquals(1, h.executor.tasks.size)
        h.executor.runAll()
        assertEquals(1, h.sent.size)
        assertArrayEquals(CommAnswerFrames.callStateUpdateIdle(), h.sent[0])
    }

    @Test
    fun responderAnswersOncePerSessionAndMessageId() {
        val h = Harness(AnswerCommMode.BOTH)
        h.responder.onSessionMessage(0x4154)
        h.responder.onSessionMessage(0x4157)
        assertFalse(h.responder.onSessionMessage(0x4154))
        assertFalse(h.responder.onSessionMessage(0x4157))
        h.executor.runAll()
        assertEquals(listOf(0x4155, 0x4158), h.sent.map { Iap2FrameParser.sessionMessageId(it) })
        assertEquals(setOf(0x4155, 0x4158), h.responder.answeredIds())
        assertEquals(listOf(0x4155 to 1, 0x4158 to 1), h.noted)
        assertEquals(1, h.diagnostics) // 诊断只跑一次
        assertTrue(h.logs.any { it.startsWith("ANSWERCOMM: tx +6.557s 11B [4154→4155] mode=1 rc=1 ok=true") })
    }

    @Test
    fun newResponderForNewSessionAnswersAgain() {
        val first = Harness(AnswerCommMode.BOTH)
        first.responder.onSessionMessage(0x4154)
        val second = Harness(AnswerCommMode.BOTH)
        assertTrue(second.responder.onSessionMessage(0x4154))
    }

    @Test
    fun responderRespectsAbModes() {
        val callOnly = Harness(AnswerCommMode.CALL_STATE_ONLY)
        assertTrue(callOnly.responder.onSessionMessage(0x4154))
        assertFalse(callOnly.responder.onSessionMessage(0x4157))
        val commOnly = Harness(AnswerCommMode.COMMUNICATIONS_ONLY)
        assertFalse(commOnly.responder.onSessionMessage(0x4154))
        assertTrue(commOnly.responder.onSessionMessage(0x4157))
        val off = Harness(AnswerCommMode.OFF)
        assertFalse(off.responder.onSessionMessage(0x4154))
        assertFalse(off.responder.onSessionMessage(0x4157))
        assertTrue(off.executor.tasks.isEmpty())
    }

    @Test
    fun responderIgnoresOtherMessages() {
        val h = Harness(AnswerCommMode.BOTH)
        for (id in listOf(0x5000, 0x10DA, 0xFFFB, 0xAA03, -1, -3)) assertFalse(h.responder.onSessionMessage(id))
        assertTrue(h.executor.tasks.isEmpty())
    }

    @Test
    fun closedSessionIsLoggedAsSkipAndNotedWithoutRc() {
        val h = Harness(AnswerCommMode.BOTH, sendResult = null)
        h.responder.onSessionMessage(0x4157)
        h.executor.runAll()
        assertTrue(h.logs.any { it.contains("ANSWERCOMM: skip") && it.contains("会话已关") })
        assertEquals(listOf(0x4158 to null), h.noted)
    }

    @Test
    fun sendExceptionIsContained() {
        val executor = QueueExecutor()
        val logs = ArrayList<String>()
        val r =
            AnswerCommResponder(
                AnswerCommMode.BOTH,
                executor,
                send = { throw IllegalStateException("boom") },
                log = { logs += it },
                sinceMs = { null },
            )
        r.onSessionMessage(0x4154)
        executor.runAll()
        assertTrue(logs.single().contains("异常 IllegalStateException: boom"))
    }

    // ---- EOFEXP 汇总 answer= ----

    @Test
    fun summaryShowsAnswerModeAndSentIds() {
        var t = 1_000L
        val round = EofRound(MediaDeferMode.OFF, answerMode = 1) { t }
        t = 7_557L
        round.noteAnswer(0x4155, 1)
        t = 8_565L
        round.noteAnswer(0x4158, null)
        assertTrue(
            round.summary(),
            round.summary().contains(" eof=- answer=1:[4155@6.557s rc=1,4158@7.565s rc=-] iap_rx=[]"),
        )
        assertTrue(EofRound(MediaDeferMode.OFF) { 0L }.summary().contains(" answer=0 iap_rx="))
    }

    // 审查 2026-12-02：runFlow 每轮 connect 前都 close()——执行器不得随 close 关闭，
    // 否则新会话的应答全被丢弃（「执行器已关，丢弃」）。worker 跨重连复用、空闲线程自退；
    // 「每会话每 msgId 至多一次」由每会话新建的 responder 保证。
    @Test
    fun workerSurvivesIdleAcrossReconnectAndAnswersOncePerSession() {
        val logs = java.util.Collections.synchronizedList(ArrayList<String>())
        val worker = AnswerCommWorker(log = { logs += it }, keepAliveMs = 50)

        fun session(
            sent: MutableList<ByteArray>,
            latch: java.util.concurrent.CountDownLatch,
        ) = AnswerCommResponder(
            mode = AnswerCommMode.CALL_STATE_ONLY,
            executor = worker.executor,
            send = { bytes ->
                sent += bytes
                latch.countDown()
                1
            },
            log = { logs += it },
            sinceMs = { null },
        )

        val sentA = java.util.Collections.synchronizedList(ArrayList<ByteArray>())
        val latchA = java.util.concurrent.CountDownLatch(1)
        assertTrue(session(sentA, latchA).onSessionMessage(0x4154))
        assertTrue(latchA.await(2, java.util.concurrent.TimeUnit.SECONDS))

        // close() + 新 connect：worker 不关；等空闲线程自退，模拟两轮之间的停顿
        val deadline = System.currentTimeMillis() + 3_000
        while (worker.poolSize() > 0 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(0, worker.poolSize())

        val sentB = java.util.Collections.synchronizedList(ArrayList<ByteArray>())
        val latchB = java.util.concurrent.CountDownLatch(1)
        val b = session(sentB, latchB)
        assertTrue(b.onSessionMessage(0x4154))
        assertFalse(b.onSessionMessage(0x4154))
        assertTrue(latchB.await(2, java.util.concurrent.TimeUnit.SECONDS))
        Thread.sleep(50)
        assertEquals(1, sentA.size)
        assertEquals(1, sentB.size)
        assertFalse(logs.any { it.contains("丢弃") })
    }
}
