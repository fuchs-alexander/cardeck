package io.github.shaonialife.cardeck.airplay

/** Epochenquelle der timing-Antworten (siehe [TimingEpoch]). */
enum class TimingEpochMode {
    /** Konstante Sitzungsepoche = gleiche Basis wie die 0xD4-Sync-Pakete (Standard). */
    SESSION,

    /** Altverhalten: aktuelle Unix-Sekunde pro Antwort (Uhr läuft mit 2x Echtzeit). */
    LEGACY,
}

/**
 * Epoche für `NativeBridge.nativeAirplayTimingRespond`.
 *
 * Rust rechnet Sekunden = upTicks/tps + epoch (+ NTP-Offset), upTicks = System.nanoTime.
 * Die Epoche muss deshalb **konstant** sein (Unix-Zeit beim Uptime-Nullpunkt). Mit der
 * aktuellen Unix-Sekunde läuft die gemeldete Uhr doppelt so schnell: Beim BMW G11 meldete
 * /feedback `timestamp` 2,000x Echtzeit und `sr≈22050` statt 44100 (2026-11-28,
 * logs/2026-11-28_20-03-21_8t/native_debug.log:481/2073/2081).
 */
internal object TimingEpoch {
    fun epochSecsUnix(
        mode: TimingEpochMode,
        nowMillis: Long,
        uptimeNanos: Long,
        sessionAnchorNtpSecs: Long,
    ): Long =
        when (mode) {
            TimingEpochMode.LEGACY -> nowMillis / 1000L
            TimingEpochMode.SESSION ->
                if (sessionAnchorNtpSecs > 0L) {
                    sessionAnchorNtpSecs - AirPlayLink.NTP_EPOCH_OFFSET_SECS
                } else {
                    nowMillis / 1000L - uptimeNanos / 1_000_000_000L
                }
        }
}
