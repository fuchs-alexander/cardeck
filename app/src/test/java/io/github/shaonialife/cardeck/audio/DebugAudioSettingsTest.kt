package io.github.shaonialife.cardeck.audio

import io.github.shaonialife.cardeck.airplay.TimingEpochMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugAudioSettingsTest {
    @Test
    fun defaultsKeepCurrentAudioBehaviourAndFixedTimingEpoch() {
        val settings = DebugAudioSettings.fromProperties { null }
        assertTrue(settings.pauseThrottle)
        assertEquals(AudioTsBase.ZERO, settings.tsBase)
        assertEquals(DebugAudioSettings.DEFAULT_PHASE_LEAD_MS, settings.phaseLeadMs)
        assertEquals(TimingEpochMode.SESSION, settings.timingEpoch)
    }

    @Test
    fun explicitPropertiesOverrideDefaults() {
        val settings =
            DebugAudioSettings.fromProperties(
                mapOf(
                    "debug.cardeck.audio_pause_throttle" to "0",
                    "debug.cardeck.audio_ts_base" to "Phase",
                    "debug.cardeck.audio_phase_lead_ms" to "500",
                    "debug.cardeck.timing_epoch" to "legacy",
                )::get,
            )
        assertFalse(settings.pauseThrottle)
        assertEquals(AudioTsBase.PHASE, settings.tsBase)
        assertEquals(500, settings.phaseLeadMs)
        assertEquals(TimingEpochMode.LEGACY, settings.timingEpoch)
    }

    @Test
    fun invalidValuesFallBack() {
        val settings =
            DebugAudioSettings.fromProperties(
                mapOf(
                    "debug.cardeck.audio_pause_throttle" to "maybe",
                    "debug.cardeck.audio_ts_base" to "x",
                    "debug.cardeck.audio_phase_lead_ms" to "99999",
                    "debug.cardeck.timing_epoch" to "",
                )::get,
            )
        assertTrue(settings.pauseThrottle)
        assertEquals(AudioTsBase.ZERO, settings.tsBase)
        assertEquals(DebugAudioSettings.DEFAULT_PHASE_LEAD_MS, settings.phaseLeadMs)
        assertEquals(TimingEpochMode.SESSION, settings.timingEpoch)
    }

    @Test
    fun phaseStartTimestampAddsLeadInSamples() {
        assertEquals(0L, AudioSender.phaseStartTs(0L, 250, 44_100))
        assertEquals(47_360L + 11_025L, AudioSender.phaseStartTs(47_360L, 250, 44_100))
        assertEquals(47_360L, AudioSender.phaseStartTs(47_360L, 0, 44_100))
    }
}
