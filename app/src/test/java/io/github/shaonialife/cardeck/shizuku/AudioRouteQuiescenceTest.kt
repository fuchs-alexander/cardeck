package io.github.shaonialife.cardeck.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AudioRouteQuiescenceTest {
    @Test
    fun processExitIsNotEnoughWaitsUntilNativePolicyDeathHasRemovedMixes() {
        var now = 0L
        var probes = 0
        awaitAudioRouteQuiescence(
            noMixes = { ++probes >= 3 },
            now = { now },
            sleep = { now += it },
        )
        assertEquals(3, probes)
        assertEquals(40L, now)
    }

    @Test
    fun unknownOrLingeringRoutesRefuseFallbackRatherThanDeletingSomebodyElsesPolicy() {
        var now = 0L
        assertThrows(IllegalStateException::class.java) {
            awaitAudioRouteQuiescence(noMixes = { false }, now = { now }, sleep = { now += it })
        }
        assertEquals(1000L, now)
        assertThrows(IllegalStateException::class.java) {
            awaitAudioRouteQuiescence(noMixes = { error("platform query unavailable") })
        }
    }
}
