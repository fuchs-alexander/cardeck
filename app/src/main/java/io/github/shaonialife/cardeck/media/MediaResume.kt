package io.github.shaonialife.cardeck.media

import android.content.Context
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.view.KeyEvent
import io.github.shaonialife.cardeck.audio.AutoplayPolicy

/** Plattformteil von „Musik beim Einsteigen fortsetzen“ (Policy: [AutoplayPolicy]). */
object MediaResume {
    private const val PREFS = "autoplay"
    private const val KEY_LAST_END = "last_end"

    fun saveLastEnd(
        context: Context,
        end: AutoplayPolicy.LastEnd,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_END, end.encode())
            .apply()
    }

    fun loadLastEnd(context: Context): AutoplayPolicy.LastEnd? =
        AutoplayPolicy.LastEnd.decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST_END, null))

    fun clearLastEnd(context: Context) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LAST_END)
            .apply()
    }

    /** Index der ersten LOKALEN Session（optional des Pakets）；Remote（Spotify Connect）nie. */
    fun pickLocalIndex(
        sessions: List<Pair<String, Boolean>>,
        packageName: String?,
    ): Int? =
        sessions
            .indexOfFirst { (pkg, remote) -> !remote && (packageName == null || pkg == packageName) }
            .takeIf { it >= 0 }

    /** Anruf/VoIP/Klingeln aktiv (Audio-Modus). */
    fun inCall(context: Context): Boolean {
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE ||
            mode == AudioManager.MODE_CALL_SCREENING
    }

    /**
     * Zuletzt aktive Medien-App fortsetzen: gezielt per MediaController (Benachrichtigungszugriff), sonst
     * Medientaste PLAY an die Media-Button-Session des Systems. @return Beschreibung für das Log.
     */
    fun play(
        context: Context,
        packageName: String?,
    ): String {
        val controller =
            runCatching {
                val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                val sessions = manager.getActiveSessions(MediaListenerService.componentName(context))
                val idx =
                    pickLocalIndex(
                        sessions.map {
                            it.packageName to
                                (
                                    it.playbackInfo?.playbackType ==
                                        android.media.session.MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE
                                )
                        },
                        packageName,
                    )
                idx?.let { sessions[it] }
            }.getOrNull()
        if (controller != null) {
            controller.transportControls.play()
            return "MediaController(${controller.packageName}).play()"
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
        return "KEYCODE_MEDIA_PLAY（无 ${packageName ?: "?"} 的活动会话）"
    }
}
