package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class AudioSetupWireTest {
    // Authentic CSeq7 body, native_debug.log:31483, 02.12.2026 19:41:58Z (244 bytes).
    private val captured =
        (
            "62706c6973743030d101025773747265616d73a103d90405060708090a0b0c0d0e0f101112131415" +
                "5b617564696f466f726d61745e617564696f4c6174656e63794d7359617564696f547970655b636f6e74726f6c506f7274" +
                "55696e707574537370665f101e737570706f72747348696768416363757261637954696d657374616d70735474797065" +
                "5f101273747265616d436f6e6e656374696f6e4944120040000010fa556d6564696111ac6408110400091066" +
                "130d3648adc1bc4a2b080b13152834434d595f6384899ea3a5abaeafb2b3b500000000000001010000000000000016" +
                "000000000000000000000000000000be"
        ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val headers = listOf("SETUP rtsp://172.16.224.1:7000/ RTSP/1.0", "CSeq: 7", "Content-Type: application/x-apple-binary-plist")

    @Test
    fun productionFactoryDoesNotArmBlankInvalidOrReleaseObservers() {
        var decrypts = 0
        var reads = 0
        val logs = mutableListOf<String>()
        for (value in listOf(null, "", " ", "31", "2001", "invalid")) {
            val session =
                AudioSetupWire.start(true, {
                    reads++
                    value
                }, true, { _, _, _ ->
                    decrypts++
                    byteArrayOf()
                }, logs::add)
            session?.accept(byteArrayOf(1, 0) + ByteArray(17))
            assertNull(session)
        }
        assertNull(
            AudioSetupWire.start(false, {
                error("release must not read property")
            }, true, { _, _, _ -> error("release decrypt") }, logs::add),
        )
        assertEquals(6, reads)
        assertEquals(0, decrypts)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun productionFactorySnapshotsPropertyBeforeFirstFrameAndCannotActivateLate() {
        var property: String? = ""
        var reads = 0
        val late =
            AudioSetupWire.start(true, {
                reads++
                property
            }, false, { _, _, _ -> null }, {})
        property = "150"
        assertNull(late)
        val armed =
            AudioSetupWire.start(true, {
                reads++
                property
            }, false, { _, _, _ -> null }, {})!!
        property = "250"
        val prepared = armed.prepare("""[{"streamType":102,"audioType":"media","audioLatencyMs":250}]""")
        assertEquals(150, prepared.requested)
        assertEquals(2, reads)
    }

    @Test
    fun authenticRustBodyDetectsIgnoredOverrideAndNeverConfusesPlanWithWire() {
        val summary = observed(captured)
        assertNotNull(summary)
        assertTrue(summary!!.contains("WIRE"))
        assertTrue(summary.contains("CSeq=7"))
        assertTrue(summary.contains("bodyKind=bplist00"))
        assertTrue(summary.contains("audioLatencyMs=250"))
        assertTrue(summary.contains("requested=150"))
        assertTrue(summary.contains("status=unchanged"))
        assertTrue(summary.contains("audioFormat=4194304"))
        assertTrue(summary.contains("spf=1024"))
        assertFalse(summary.contains("952028282352323115"))
        assertFalse(summary.contains("172.16.224"))
    }

    @Test
    fun wireConfirmationRequiresActualRequestedValue() {
        // Change just the captured one-byte 250 integer value, not JSON supplied to the plan.
        val actual = captured.copyOf()
        val latency = actual.indices.single { it > 1 && actual[it - 1] == 0x10.toByte() && actual[it] == 0xfa.toByte() }
        actual[latency] = 150.toByte()
        val summary = observed(actual)
        assertTrue(summary.contains("audioLatencyMs=150"))
        assertTrue(summary.contains("status=confirmed"))
        assertTrue(observed(captured, "250").contains("status=unchanged"))
    }

    @Test
    fun sessionScreenMalformedAndWrongTypeBodiesAreNeverDumped() {
        assertNull(withoutPlan(listOf("POST /command RTSP/1.0"), captured))
        assertNull(withoutPlan(headers, byteArrayOf(1, 2, 3)))
        assertNull(withoutPlan(headers, captured.copyOf(100)))
        val wrongType = captured.copyOf()
        val index = wrongType.indices.single { it > 0 && wrongType[it - 1] == 0x10.toByte() && wrongType[it] == 0x66.toByte() }
        wrongType[index] = 100
        assertNull(withoutPlan(headers, wrongType))
        assertNull(withoutPlan(headers, ByteArray(100_000)))
    }

    @Test
    fun passiveObserverFollowsFragmentedCoalescedMessagesWithoutLoggingSessionSecrets() {
        val logs = mutableListOf<String>()
        val observer = AudioSetupWire.start(true, { "150" }, false, { _, _, _ -> null }, logs::add)!!
        val session = "SETUP /setup RTSP/1.0\r\nCSeq: 3\r\nContent-Length: 13\r\n\r\nSECRET-KEY!!?"
        val audio = "SETUP /setup RTSP/1.0\r\nCSeq: 7\r\nContent-Length: ${captured.size}\r\n\r\n".toByteArray() + captured
        val combined = session.toByteArray() + audio + audio
        combined.toList().chunked(17).forEach { observer.accept(it.toByteArray()) }
        assertEquals(2, logs.size)
        assertTrue(logs.all { it.contains("audioLatencyMs=250") && !it.contains("SECRET") })
    }

    @Test
    fun encryptedObserverMaintainsCounterAcrossNonAudioAndAudioFrames() {
        val logs = mutableListOf<String>()
        val observedCounters = mutableListOf<Int>()
        val messages =
            listOf(
                "RECORD / RTSP/1.0\r\nCSeq: 5\r\n\r\n".toByteArray(),
                "SETUP / RTSP/1.0\r\nCSeq: 7\r\nContent-Length: ${captured.size}\r\n\r\n".toByteArray() + captured,
            )
        val observer =
            AudioSetupWire.start(true, { "150" }, true, { nonce, _, sealed ->
                observedCounters += nonce[4].toInt()
                sealed.copyOf(sealed.size - 16)
            }, logs::add)!!
        val encryptedFrames =
            messages
                .flatMap { message ->
                    (byteArrayOf(message.size.toByte(), (message.size shr 8).toByte()) + message + ByteArray(16)).toList()
                }.toByteArray()
        encryptedFrames.toList().chunked(11).forEach { observer.accept(it.toByteArray()) }
        assertEquals(listOf(0, 1), observedCounters)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("audioLatencyMs=250"))
    }

    private val nativePlan =
        """[{"streamType":102,"audioType":"media","audioFormat":4194304,"audioLatencyMs":250,"controlPort":44132}]"""

    private fun actual150(): ByteArray =
        captured.copyOf().apply {
            this[indices.single { it > 0 && this[it - 1] == 0x10.toByte() && this[it] == 0xfa.toByte() }] = 150.toByte()
        }

    private fun frame(
        cseq: Int,
        body: ByteArray,
    ): ByteArray = "SETUP / RTSP/1.0\r\nCSeq: $cseq\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body

    private fun observed(
        body: ByteArray,
        property: String = "150",
    ): String {
        val logs = mutableListOf<String>()
        val session = AudioSetupWire.start(true, { property }, false, { _, _, _ -> null }, logs::add)!!
        session.accept("RECORD / RTSP/1.0\r\nCSeq: 5\r\n\r\n".toByteArray())
        val prepared = session.prepare(nativePlan)
        session.accept(frame(7, body))
        session.finish(prepared)
        return logs.single()
    }

    private fun withoutPlan(
        headers: List<String>,
        body: ByteArray,
    ): String? {
        val logs = mutableListOf<String>()
        val session = AudioSetupWire.start(true, { "150" }, false, { _, _, _ -> null }, logs::add)!!
        session.accept((headers + "Content-Length: ${body.size}").joinToString("\r\n", postfix = "\r\n\r\n").toByteArray() + body)
        return logs.firstOrNull { it.contains("AUDIOSETUPEXP WIRE plan=") }
    }

    @Test
    fun profileMismatchOrMissingFieldsCannotConfirmRequestedLatency() {
        val wrongFormat =
            actual150().apply {
                this[indices.single { it > 1 && this[it - 2] == 0x12.toByte() && this[it] == 0x40.toByte() }] = 0x80.toByte()
            }
        val wrongSpf =
            actual150().apply {
                this[indices.single { it > 0 && this[it - 1] == 0x11.toByte() && this[it] == 0x04.toByte() }] = 0x02
            }
        val wrongPort =
            actual150().apply {
                this[indices.single { it > 0 && this[it - 1] == 0xac.toByte() && this[it] == 0x64.toByte() }] = 0x65
            }
        val missing =
            listOf("audioFormat", "spf", "controlPort").map { key ->
                actual150().apply {
                    val start = String(this, Charsets.ISO_8859_1).indexOf(key)
                    this[start] = 'X'.code.toByte()
                }
            }
        for (body in listOf(wrongFormat, wrongSpf, wrongPort) + missing) {
            val logs = mutableListOf<String>()
            val session = AudioSetupWire.start(true, { "150" }, false, { _, _, _ -> null }, logs::add)!!
            session.accept("RECORD / RTSP/1.0\r\nCSeq: 5\r\n\r\n".toByteArray())
            session.prepare(nativePlan)
            session.accept(frame(7, body))
            assertTrue(logs.none { it.contains("status=confirmed") })
        }
        assertTrue(withoutPlan(headers, actual150())?.contains("status=confirmed") != true)
    }

    @Test
    fun productionSessionBindsWireToCurrentRoundAndNeverReconfirmsLateOrRepeatedRequests() {
        val logs = mutableListOf<String>()
        val session = AudioSetupWire.start(true, { "150" }, false, { _, _, _ -> null }, logs::add)!!
        session.accept("RECORD / RTSP/1.0\r\nCSeq: 5\r\n\r\n".toByteArray())
        session.prepare(nativePlan)
        session.accept(frame(7, actual150()))
        assertEquals(1, logs.count { it.contains("status=confirmed") })
        session.prepare(nativePlan)
        session.accept(frame(7, actual150())) // delayed previous round, already-observed CSeq/stream
        assertEquals(1, logs.count { it.contains("status=confirmed") })
        session.accept(frame(8, actual150())) // same old stream with fresh CSeq is not new proof either
        assertEquals(1, logs.count { it.contains("status=confirmed") })

        val freshConnection = mutableListOf<String>()
        val next = AudioSetupWire.start(true, { "150" }, false, { _, _, _ -> null }, freshConnection::add)!!
        next.accept(frame(7, actual150())) // no plan in this connection: no global Prepared carry-over
        assertTrue(freshConnection.none { it.contains("status=confirmed") })
    }

    @Test
    fun completedRoundsAllowFreshDynamicStreamButNeverReuseConnectionId() {
        val logs = mutableListOf<String>()
        val session = AudioSetupWire.start(true, { "150" }, false, { _, _, _ -> null }, logs::add)!!
        session.accept("RECORD / RTSP/1.0\r\nCSeq: 5\r\n\r\n".toByteArray())
        val first = session.prepare(nativePlan)
        session.accept(frame(7, actual150()))
        session.finish(first)
        val second = session.prepare(nativePlan)
        val freshId =
            actual150().apply {
                this[indices.single { it > 0 && this[it - 1] == 0x4a.toByte() && this[it] == 0x2b.toByte() }] = 0x2c
            }
        session.accept(frame(9, freshId))
        session.finish(second)
        assertEquals(2, logs.count { it.contains("status=confirmed") })
        val third = session.prepare(nativePlan)
        session.accept(frame(10, actual150()))
        session.finish(third)
        assertEquals(2, logs.count { it.contains("status=confirmed") })
        assertTrue(logs.none { it.contains("952028282352323115") })
    }

    @Test
    fun incompleteRoundWrongExpectedStreamAndWrongFinishOwnerFailClosed() {
        for (variant in 0..3) {
            val logs = mutableListOf<String>()
            val session = AudioSetupWire.start(true, { "150" }, false, { _, _, _ -> null }, logs::add)!!
            session.accept("RECORD / RTSP/1.0\r\nCSeq: 5\r\n\r\n".toByteArray())
            when (variant) {
                0 -> {
                    val old = session.prepare(nativePlan)
                    session.finish(old)
                }
                1 -> session.prepare(nativePlan) // overlap before previous audio reaches wire
                2 -> {
                    val explicitId = nativePlan.replace("\"controlPort\":44132", "\"controlPort\":44132,\"streamConnectionID\":123")
                    session.prepare(explicitId)
                    session.accept(frame(7, actual150()))
                }
                3 -> {
                    session.prepare(nativePlan)
                    session.finish(AudioSetupLatency.Prepared(nativePlan)) // foreign plan ownership
                }
            }
            session.prepare(nativePlan)
            session.accept(frame(9, actual150()))
            assertTrue(logs.none { it.contains("status=confirmed") })
        }
    }

    @Test
    fun wireMustFollowScreenThenAudioOrderInPreparedNativePlan() {
        val plan = nativePlan.replace("[", """[{"streamType":110},""")
        val logs = mutableListOf<String>()
        val session = AudioSetupWire.start(true, { "150" }, false, { _, _, _ -> null }, logs::add)!!
        session.accept("RECORD / RTSP/1.0\r\nCSeq: 5\r\n\r\n".toByteArray())
        session.prepare(plan)
        session.accept(frame(7, actual150()))
        assertTrue(logs.none { it.contains("status=confirmed") })
    }

    @Test
    fun audioEnabledDynamicallyAfterCompletedScreenOnlyPlanHasItsOwnProof() {
        val screen =
            "62706c6973743030d101025773747265616d73a103d104055474797065106e080b1315181d000000000000010100000000000000060000000000000000000000000000001f"
                .chunked(2)
                .map { it.toInt(16).toByte() }
                .toByteArray()
        val logs = mutableListOf<String>()
        val session = AudioSetupWire.start(true, { "150" }, false, { _, _, _ -> null }, logs::add)!!
        session.accept("RECORD / RTSP/1.0\r\nCSeq: 5\r\n\r\n".toByteArray())
        val first = session.prepare("""[{"streamType":110}]""")
        session.accept(frame(6, screen))
        session.finish(first)
        val second = session.prepare(nativePlan)
        session.accept(frame(8, actual150()))
        session.finish(second)
        assertEquals(1, logs.count { it.contains("status=confirmed") })
    }
}
