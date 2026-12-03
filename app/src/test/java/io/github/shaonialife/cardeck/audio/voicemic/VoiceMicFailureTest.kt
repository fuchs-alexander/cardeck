package io.github.shaonialife.cardeck.audio.voicemic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class VoiceMicFailureTest {
    private val secret = "PRIVATE_SPEECH_KEY_BYTES_DO_NOT_LOG"

    @Test fun ownCodesAreAllowlistedWithoutCauseOrSuppressedMessages() {
        for (code in VoiceMicFailure.Code.entries) {
            val error =
                VoiceMicFailure(code).apply {
                    initCause(IOException(secret))
                    addSuppressed(IllegalStateException(secret))
                }
            val diagnostic = VoiceMicFailure.diagnostic(error, VoiceMicFailure.Phase.RECEIVE_DECODE)
            assertEquals("phase=RECEIVE_DECODE code=$code exception=VoiceMicFailure", diagnostic)
            assertFalse(diagnostic.contains(secret))
        }
    }

    @Test fun arbitraryMessageCannotSpoofAnAllowlistedCode() {
        val error = UnsupportedOperationException("EOS_TIMEOUT UNSUPPORTED_SSRC $secret")
        val diagnostic = VoiceMicFailure.diagnostic(error, VoiceMicFailure.Phase.OPEN)
        assertEquals("phase=OPEN code=UNKNOWN exception=UnsupportedOperationException", diagnostic)
        assertFalse(diagnostic.contains(secret))
        assertFalse(diagnostic.contains("EOS_TIMEOUT"))
    }

    @Test fun workerReportsFixedOpenSetupAndReceivePhasesWithoutMessages() {
        for (phase in listOf(VoiceMicFailure.Phase.OPEN, VoiceMicFailure.Phase.SETUP, VoiceMicFailure.Phase.RECEIVE_DECODE)) {
            val logs = CopyOnWriteArrayList<String>()
            val worker =
                VoiceMicWorker(
                    open = {
                        if (phase == VoiceMicFailure.Phase.OPEN) throw IOException(secret)
                        object : VoiceMicWorker.Resources {
                            override val port = 1234

                            override fun run(running: () -> Boolean): Unit = throw IOException(secret)

                            override fun unblock() {}

                            override fun close() {}
                        }
                    },
                    setup = { _, _ ->
                        if (phase == VoiceMicFailure.Phase.SETUP) throw IOException(secret)
                        true
                    },
                    fallback = { error("no attempted remote request in this boundary test") },
                    log = logs::add,
                )
            worker.start()
            assertTrue(worker.awaitClosed(3000))
            assertTrue(logs.contains("HUMIC: stopped phase=$phase code=UNKNOWN exception=IOException"))
            assertFalse(logs.any { it.contains(secret) })
        }
    }

    @Test fun workerDistinguishesUnblockAndOwnEosFinalizeFailureSafely() {
        val logs = CopyOnWriteArrayList<String>()
        val worker =
            VoiceMicWorker(
                open = {
                    object : VoiceMicWorker.Resources {
                        override val port = 1234

                        override fun run(running: () -> Boolean) {}

                        override fun unblock(): Unit = throw IOException(secret)

                        override fun close(): Unit =
                            throw VoiceMicFailure(VoiceMicFailure.Code.EOS_TIMEOUT).apply {
                                initCause(IOException(secret))
                            }
                    }
                },
                setup = { _, _ -> true },
                fallback = { error("unsent") },
                log = logs::add,
            )
        worker.start()
        assertTrue(worker.awaitClosed(3000))
        assertTrue(logs.contains("HUMIC: unblock-failed phase=UNBLOCK code=UNKNOWN exception=IOException"))
        assertTrue(logs.contains("HUMIC: finalize-failed phase=FINALIZE code=EOS_TIMEOUT exception=VoiceMicFailure"))
        assertFalse(logs.any { it.contains(secret) })
    }
}
