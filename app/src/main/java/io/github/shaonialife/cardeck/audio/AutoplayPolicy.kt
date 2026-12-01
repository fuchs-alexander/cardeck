package io.github.shaonialife.cardeck.audio

/**
 * „Musik beim Einsteigen fortsetzen“ (wie iPhone/CarPlay): Beim Sitzungsende wird gemerkt, ob Medien liefen;
 * steht die nächste Sitzung (Video + Audio-Route), wird die zuletzt aktive Medien-App fortgesetzt.
 *
 * Zeitfenster [WINDOW_MS] = 18 h: deckt „abends abstellen, morgens losfahren“ (typisch 12–16 h) ab, aber
 * nicht das Wochenende/mehrere Tage – nach so langer Pause erwartet niemand, dass Musik von selbst losgeht.
 */
object AutoplayPolicy {
    const val WINDOW_MS = 18L * 3_600_000L

    enum class Decision {
        PLAY,
        SKIP_DISABLED,
        SKIP_NO_HISTORY,
        SKIP_WAS_PAUSED,
        SKIP_TOO_OLD,
        SKIP_IN_CALL,
        SKIP_RETENTION,
        SKIP_ALREADY_PLAYING,
    }

    data class LastEnd(
        val playing: Boolean,
        val endedAtMs: Long,
        val packageName: String?,
    ) {
        fun encode(): String = "$playing|$endedAtMs|${packageName.orEmpty()}"

        companion object {
            fun decode(raw: String?): LastEnd? {
                val parts = raw?.split('|') ?: return null
                if (parts.size != 3) return null
                val playing = parts[0].toBooleanStrictOrNull() ?: return null
                val at = parts[1].toLongOrNull() ?: return null
                return LastEnd(playing, at, parts[2].ifEmpty { null })
            }
        }
    }

    data class Input(
        val enabled: Boolean,
        val lastEnd: LastEnd?,
        val nowMs: Long,
        val inCall: Boolean,
        /** Wiederaufbau innerhalb der Retention: dort setzt das bestehende Retention-Resume fort. */
        val retentionReconnect: Boolean,
        val alreadyPlaying: Boolean,
    )

    fun decide(i: Input): Decision =
        when {
            !i.enabled -> Decision.SKIP_DISABLED
            i.retentionReconnect -> Decision.SKIP_RETENTION
            i.inCall -> Decision.SKIP_IN_CALL
            i.alreadyPlaying -> Decision.SKIP_ALREADY_PLAYING
            i.lastEnd == null -> Decision.SKIP_NO_HISTORY
            !i.lastEnd.playing -> Decision.SKIP_WAS_PAUSED
            i.nowMs - i.lastEnd.endedAtMs !in 0..WINDOW_MS -> Decision.SKIP_TOO_OLD
            else -> Decision.PLAY
        }
}
