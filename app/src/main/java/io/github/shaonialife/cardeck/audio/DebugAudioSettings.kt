package io.github.shaonialife.cardeck.audio

import io.github.shaonialife.cardeck.BuildConfig
import io.github.shaonialife.cardeck.airplay.TimingEpochMode

/** RTP-Zeitbasis des Audiostroms. */
enum class AudioTsBase {
    /** ts beginnt bei 0 (bisheriges Verhalten, Audi-erprobt). */
    ZERO,

    /** ts beginnt bei der /feedback-sampleTime des Autos plus Vorlauf. */
    PHASE,
}

/**
 * Audio- und Timing-Experimente, nur im Debug-Build über `debug.cardeck.*`-Props.
 * Release: [read] liefert null, dann gelten die Standardwerte.
 */
class DebugAudioSettings private constructor(
    val pauseThrottle: Boolean,
    val tsBase: AudioTsBase,
    val phaseLeadMs: Int,
    val timingEpoch: TimingEpochMode,
) {
    companion object {
        const val DEFAULT_PHASE_LEAD_MS = 250

        fun read(): DebugAudioSettings? {
            if (!BuildConfig.DEBUG) return null
            val getter =
                runCatching {
                    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                }.getOrNull()
            return fromProperties { runCatching { getter?.invoke(null, it) as? String }.getOrNull() }
        }

        fun fromProperties(get: (String) -> String?): DebugAudioSettings {
            fun property(key: String): String? = get("debug.cardeck.$key")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

            val pauseThrottle =
                when (property("audio_pause_throttle")) {
                    "0", "false", "off" -> false
                    else -> true
                }
            val tsBase = if (property("audio_ts_base") == "phase") AudioTsBase.PHASE else AudioTsBase.ZERO
            val lead = property("audio_phase_lead_ms")?.toIntOrNull()?.takeIf { it in 0..2000 } ?: DEFAULT_PHASE_LEAD_MS
            val timingEpoch = if (property("timing_epoch") == "legacy") TimingEpochMode.LEGACY else TimingEpochMode.SESSION
            return DebugAudioSettings(pauseThrottle, tsBase, lead, timingEpoch)
        }
    }
}
