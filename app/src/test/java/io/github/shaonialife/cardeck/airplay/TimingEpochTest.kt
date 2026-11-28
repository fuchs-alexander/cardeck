package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertEquals
import org.junit.Test

class TimingEpochTest {
    /** Antwortzeit wie in Rust: Sekunden = upTicks/tps + epoch (+ NTP-Offset, hier weggelassen). */
    private fun replySecs(
        mode: TimingEpochMode,
        unixMillis: Long,
        uptimeNanos: Long,
        anchorNtpSecs: Long,
    ): Long = uptimeNanos / 1_000_000_000L + TimingEpoch.epochSecsUnix(mode, unixMillis, uptimeNanos, anchorNtpSecs)

    @Test
    fun legacyEpochMakesReplyClockRunTwiceAsFast() {
        // BMW G11 2026-11-28: Feedback-timestamp lief mit 2,000x Echtzeit (sr≈22050 bei 44100).
        val bootUnix = 1_795_887_274L
        val t0 = replySecs(TimingEpochMode.LEGACY, (bootUnix + 3_000) * 1000, 3_000_000_000_000L, 0)
        val t1 = replySecs(TimingEpochMode.LEGACY, (bootUnix + 3_100) * 1000, 3_100_000_000_000L, 0)
        assertEquals(200L, t1 - t0)
    }

    @Test
    fun sessionEpochKeepsReplyClockRealTimeAndOnSyncPacketBase() {
        val bootUnix = 1_795_887_274L
        val anchor = bootUnix + AirPlayLink.NTP_EPOCH_OFFSET_SECS
        val t0 = replySecs(TimingEpochMode.SESSION, (bootUnix + 3_000) * 1000, 3_000_000_000_000L, anchor)
        val t1 = replySecs(TimingEpochMode.SESSION, (bootUnix + 3_100) * 1000, 3_100_000_000_000L, anchor)
        assertEquals(100L, t1 - t0)
        // Gleiche Basis wie Sync-Paket (epochNtpSecs = anchor): Unix-Zeit + Uptime-Fortschritt.
        assertEquals(bootUnix + 3_000, t0)
    }

    @Test
    fun sessionEpochWithoutAnchorFallsBackToBootEpoch() {
        val bootUnix = 1_795_887_274L
        val epoch = TimingEpoch.epochSecsUnix(TimingEpochMode.SESSION, (bootUnix + 3_000) * 1000 + 400, 3_000_000_000_000L, 0)
        assertEquals(bootUnix, epoch)
    }
}
