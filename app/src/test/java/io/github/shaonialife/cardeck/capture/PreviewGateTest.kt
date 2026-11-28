package io.github.shaonialife.cardeck.capture

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewGateTest {
    private val stops = mutableListOf<String>()
    private val stopper = PreviewGate.Stopper { reason -> stops += reason }

    @After
    fun tearDown() {
        PreviewGate.release(stopper)
        PreviewGate.preemptForSession("cleanup")
    }

    @Test
    fun previewRefusedWhileSessionBusy() {
        assertFalse(PreviewGate.tryAcquire({ true }, stopper))
        assertFalse(PreviewGate.isActive)
        assertTrue(stops.isEmpty())
    }

    @Test
    fun previewAcquiredWhenIdle() {
        assertTrue(PreviewGate.tryAcquire({ false }, stopper))
        assertTrue(PreviewGate.isActive)
    }

    @Test
    fun secondPreviewRefused() {
        assertTrue(PreviewGate.tryAcquire({ false }, stopper))
        val other = PreviewGate.Stopper { }
        assertFalse(PreviewGate.tryAcquire({ false }, other))
    }

    @Test
    fun sessionStartStopsRunningPreview() {
        assertTrue(PreviewGate.tryAcquire({ false }, stopper))
        assertTrue(PreviewGate.preemptForSession("endpoint:test"))
        assertEquals(listOf("endpoint:test"), stops)
        assertFalse(PreviewGate.isActive)
        // zweiter Sitzungsstart: nichts mehr zu beenden
        assertFalse(PreviewGate.preemptForSession("endpoint:again"))
        assertEquals(1, stops.size)
    }

    @Test
    fun preemptWithoutPreviewIsNoop() {
        assertFalse(PreviewGate.preemptForSession("startConnection"))
        assertTrue(stops.isEmpty())
    }

    @Test
    fun releaseOnlyByOwner() {
        assertTrue(PreviewGate.tryAcquire({ false }, stopper))
        PreviewGate.release(PreviewGate.Stopper { })
        assertTrue(PreviewGate.isActive)
        PreviewGate.release(stopper)
        assertFalse(PreviewGate.isActive)
    }

    @Test
    fun stopperExceptionDoesNotBreakSession() {
        val throwing = PreviewGate.Stopper { error("boom") }
        assertTrue(PreviewGate.tryAcquire({ false }, throwing))
        assertTrue(PreviewGate.preemptForSession("x"))
        assertFalse(PreviewGate.isActive)
    }
}
