package io.github.shaonialife.cardeck.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyLoopbackCaptureTest {
    @Test
    fun normallyReturningUnregisterWithResidualNativeMixDoesNotPermitLegacyFallback() {
        val platform = Platform(failStart = true)
        platform.nativeMixRemains = true
        val capture = PolicyLoopbackCapture(platform) { platform.events += "pause" }
        assertThrows(IllegalStateException::class.java) { capture.start(44100) }
        assertFalse("Unregister success must not mean native cleanup success", capture.closed)
        assertTrue(platform.events.contains("unregister"))
        platform.nativeMixRemains = false
        capture.close()
        assertTrue(capture.closed)
    }

    @Test
    fun unknownNativeQuiescenceRetainsOwnershipEvenAfterNormalUnregister() {
        val platform = Platform()
        val capture = PolicyLoopbackCapture(platform) { platform.events += "pause" }
        capture.start(44100)
        platform.nativeQueryFails = true
        assertThrows(IllegalStateException::class.java) { capture.close() }
        assertFalse(capture.closed)
        platform.nativeQueryFails = false
        capture.close()
        assertTrue(capture.closed)
    }

    // A wrong route flag/usage/format, address-zero recorder, or release-before-pause breaks these.
    @Test
    fun routesOnlyMediaGameAndNavigationWithoutRenderingAndUsesRegisteredAddress() {
        val platform = Platform()
        val capture = PolicyLoopbackCapture(platform) { platform.events += "pause" }
        capture.start(44100)
        assertNotNull(platform.request)
        assertEquals(listOf(1, 14, 12), platform.request!!.usages)
        assertEquals(2, platform.request!!.routeFlags)
        assertEquals(44100, platform.request!!.sampleRate)
        assertEquals("registered-mix-17", platform.recordAddress)
        assertEquals(4, capture.read(ByteArray(4)))
        capture.close()
        capture.close()
        assertEquals(listOf("register", "record", "start", "pause", "record-release", "unregister"), platform.events)
    }

    @Test
    fun invalidDynamicAddressNeverCreatesRecorderAndPausesBeforeUnregister() {
        for (address in listOf("", "0")) {
            val platform = Platform(address)
            val capture = PolicyLoopbackCapture(platform) { platform.events += "pause" }
            assertThrows(IllegalStateException::class.java) { capture.start(44100) }
            assertNull(platform.recordAddress)
            assertEquals(listOf("register", "pause", "unregister"), platform.events)
            assertTrue(capture.closed)
        }
    }

    @Test
    fun partiallyFailedRegistrationIsStillOwnedAndUnregisteredAfterPause() {
        val platform = Platform(failRegister = true)
        val capture = PolicyLoopbackCapture(platform) { platform.events += "pause" }
        assertThrows(IllegalStateException::class.java) { capture.start(44100) }
        assertEquals(listOf("register", "pause", "unregister"), platform.events)
        assertTrue(capture.closed)
    }

    @Test
    fun recorderStartFailureReleasesPartialRecorderBeforePolicy() {
        val platform = Platform(failStart = true)
        val capture = PolicyLoopbackCapture(platform) { platform.events += "pause" }
        assertThrows(IllegalStateException::class.java) { capture.start(44100) }
        assertEquals(listOf("register", "record", "start", "pause", "record-release", "unregister"), platform.events)
    }

    @Test
    fun pauseFailureRetainsRouteOwnershipAndPreventsSuccessfulCleanup() {
        val platform = Platform()
        var fail = true
        val capture =
            PolicyLoopbackCapture(platform) {
                platform.events += "pause"
                check(!fail) { "host unavailable" }
            }
        capture.start(44100)
        assertThrows(IllegalStateException::class.java) { capture.close() }
        assertFalse(capture.closed)
        assertFalse(platform.events.contains("unregister"))
        fail = false
        capture.close()
        assertTrue(capture.closed)
    }

    @Test
    fun unregisterFailureRetainsOwnershipAndDoesNotReleaseRecorderTwice() {
        val platform = Platform()
        val capture = PolicyLoopbackCapture(platform) { platform.events += "pause" }
        capture.start(44100)
        platform.failUnregister = true
        assertThrows(IllegalStateException::class.java) { capture.close() }
        assertFalse(capture.closed)
        platform.failUnregister = false
        capture.close()
        assertEquals(1, platform.events.count { it == "record-release" })
        assertTrue(capture.closed)
    }

    @Test
    fun unsupportedRateDoesNotRegisterAnyRoute() {
        val platform = Platform()
        val capture = PolicyLoopbackCapture(platform) {}
        assertThrows(IllegalArgumentException::class.java) { capture.start(48000) }
        assertTrue(platform.events.isEmpty())
    }

    private class Platform(
        private val address: String = "registered-mix-17",
        private val failRegister: Boolean = false,
        private val failStart: Boolean = false,
    ) : PolicyLoopbackCapture.Platform {
        val events = mutableListOf<String>()
        var request: PolicyLoopbackCapture.Request? = null
        var recordAddress: String? = null
        var failUnregister = false
        var nativeMixRemains = false
        var nativeQueryFails = false

        override fun register(request: PolicyLoopbackCapture.Request): String {
            this.request = request
            events += "register"
            check(!failRegister) { "registration outcome unknown" }
            return address
        }

        override fun createRecord(
            address: String,
            sampleRate: Int,
        ) {
            recordAddress = address
            events += "record"
        }

        override fun startRecord() {
            events += "start"
            check(!failStart) { "start failed" }
        }

        override fun read(pcm: ByteArray): Int = 4

        override fun releaseRecord() {
            events += "record-release"
        }

        override fun unregister() {
            events += "unregister"
            check(!failUnregister)
        }

        override fun awaitRouteRemoval() {
            check(!nativeQueryFails) { "Native query unavailable" }
            check(!nativeMixRemains) { "Native mix survived successful unregister" }
        }
    }
}
