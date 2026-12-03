package io.github.shaonialife.cardeck.input

import android.content.Context
import android.media.AudioAttributes
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.PlaybackInfoBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class AssistantMusicAndroidTest {
    @Test
    fun adapterRetainsActualSessionTokenRegistersCallbackAndUsesOnlyTargetedControls() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val session = MediaSession(ctx, "assistant-pause-test")
        val version = AssistantMediaUserIntent.version()

        fun state(value: Int) = PlaybackState.Builder().setState(value, 0, 1f).build()
        val controller = MediaController(ctx, session.sessionToken)
        // Robolectric 的 transport shadow 不模拟 Binder 往返；显式交付系统状态/回调。
        val shadow = shadowOf(controller)
        shadow.setPlaybackState(state(PlaybackState.STATE_PLAYING))
        shadow.setPlaybackInfo(
            PlaybackInfoBuilder
                .newBuilder()
                .setVolumeType(MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .build(),
        )
        val adapter = AssistantMusicAndroidController(controller)
        val observed = mutableListOf<AssistantMusicState?>()
        val watch = adapter.observe(observed::add)
        assertEquals(session.sessionToken, adapter.token)
        assertTrue(adapter.state()?.local == true)
        adapter.pause()
        assertEquals(PlaybackState.ACTION_PAUSE, shadowOf(controller.transportControls).lastPerformedAction)
        shadow.executeOnPlaybackStateChanged(state(PlaybackState.STATE_PAUSED))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(observed.any { it?.playback == AssistantMusicPlayback.PAUSED })
        adapter.play()
        assertEquals(PlaybackState.ACTION_PLAY, shadowOf(controller.transportControls).lastPerformedAction)
        assertEquals(version, AssistantMediaUserIntent.version())
        shadow.setPlaybackInfo(
            PlaybackInfoBuilder
                .newBuilder()
                .setVolumeType(MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .build(),
        )
        assertFalse(adapter.state()?.local == true)
        watch.close()
        assertTrue(shadow.callbacks.isEmpty())
        session.release()
    }
}
