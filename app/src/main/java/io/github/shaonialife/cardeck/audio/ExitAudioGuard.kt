package io.github.shaonialife.cardeck.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.KeyEvent

/**
 * Sitzungsende ohne lauten Handy-Lautsprecher (wie iPhone/Android Auto beim Trennen).
 *
 * Solange CarDeck Medien per REMOTE_SUBMIX bzw. PlaybackCapture abgreift, fällt die Ausgabe nach dem Stopp
 * sofort auf den Lautsprecher zurück – bei 30/30 laut (8T, 2026-11-29 21:48). Darum: erst pausieren
 * (Media-Taste PAUSE an die aktive Session) und dauerhaften Audiofokus nehmen (Player ohne Session pausieren
 * ebenfalls, kein Auto-Resume wie bei transientem Verlust), danach die Aufnahme/Route freigeben.
 */
object ExitAudioGuard {
    /** @return true, wenn pausiert wurde (Aufnahme war aktiv). */
    fun releaseRoute(
        captureActive: Boolean,
        pauseMedia: () -> Unit,
        takeFocus: () -> Unit,
        stopCapture: () -> Unit,
    ): Boolean {
        if (captureActive) {
            runCatching(pauseMedia)
            runCatching(takeFocus)
        }
        stopCapture()
        return captureActive
    }

    /** CarDeck hat beim Verbindungsabbruch (Retention) selbst pausiert → beim Wiederaufbau fortsetzen. */
    @Volatile
    private var pausedForRetention = false

    fun notePausedForRetention() {
        pausedForRetention = true
    }

    fun clearResume() {
        pausedForRetention = false
    }

    /** Einmalig true, wenn wir pausiert hatten UND die Sitzung innerhalb der Retention wieder steht. */
    fun consumeResume(retentionReconnect: Boolean): Boolean {
        val resume = pausedForRetention && retentionReconnect
        pausedForRetention = false
        return resume
    }

    fun playActiveMedia(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
    }

    fun pauseActiveMedia(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
    }

    /** Dauerhaften Fokus kurz nehmen und wieder abgeben: Fokusverlust LOSS pausiert ohne Auto-Resume. */
    fun grabAndReleaseFocus(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val req =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                ).setOnAudioFocusChangeListener { }
                .build()
        if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            am.abandonAudioFocusRequest(req)
        }
    }
}
