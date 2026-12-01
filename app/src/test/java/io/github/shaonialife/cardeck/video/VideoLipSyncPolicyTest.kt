package io.github.shaonialife.cardeck.video

import io.github.shaonialife.cardeck.video.VideoLipSyncPolicy.Reason
import io.github.shaonialife.cardeck.video.VideoLipSyncPolicy.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoLipSyncPolicyTest {
    private val yt = "app.morphe.android.youtube"

    @Test
    fun knownVideoPackagesIncludeUserApps() {
        listOf(
            "app.morphe.android.youtube",
            "app.smarttube.fdroid",
            "org.smarttube.stable",
            "com.google.android.youtube",
        ).forEach { assertTrue(it, VideoLipSyncPolicy.isVideoPackage(it)) }
        assertTrue(!VideoLipSyncPolicy.isVideoPackage("com.spotify.music"))
        assertTrue(!VideoLipSyncPolicy.isVideoPackage(null))
    }

    @Test
    fun foregroundVideoAppActivatesDelay() {
        val d = VideoLipSyncPolicy.decide(yt, emptyList(), audioToCar = true, configuredMs = 300)
        assertEquals(300, d.targetMs)
        assertEquals(Reason.FOREGROUND, d.reason)
        assertEquals(yt, d.pkg)
    }

    @Test
    fun locallyPlayingVideoSessionActivatesDelayWhenForegroundUnknown() {
        val d =
            VideoLipSyncPolicy.decide(
                null,
                listOf("com.spotify.music", "com.google.android.youtube"),
                audioToCar = true,
                configuredMs = 250,
            )
        assertEquals(250, d.targetMs)
        assertEquals(Reason.MEDIA_SESSION, d.reason)
        assertEquals("com.google.android.youtube", d.pkg)
    }

    @Test
    fun backgroundVideoBehindKnownNonVideoForegroundKeepsZeroDelay() {
        // YouTube spielt im Hintergrund, Maps ist im CarPlay-Vordergrund → Touch nicht verzögern
        val d =
            VideoLipSyncPolicy.decide(
                "com.google.android.apps.maps",
                listOf("com.google.android.youtube"),
                audioToCar = true,
                configuredMs = 300,
            )
        assertEquals(0, d.targetMs)
        assertEquals(Reason.NON_VIDEO_FOREGROUND, d.reason)
        assertEquals("com.google.android.apps.maps", d.pkg)
    }

    @Test
    fun backgroundVideoBehindLauncherKeepsZeroDelay() {
        val d =
            VideoLipSyncPolicy.decide(
                VideoLipSyncPolicy.LAUNCHER_FOREGROUND,
                listOf(yt),
                audioToCar = true,
                configuredMs = 300,
            )
        assertEquals(0, d.targetMs)
        assertEquals(Reason.NON_VIDEO_FOREGROUND, d.reason)
        assertTrue(!VideoLipSyncPolicy.isVideoPackage(VideoLipSyncPolicy.LAUNCHER_FOREGROUND))
    }

    @Test
    fun foregroundVideoWinsEvenIfAnotherAppPlays() {
        val d = VideoLipSyncPolicy.decide(yt, listOf("com.spotify.music"), audioToCar = true, configuredMs = 300)
        assertEquals(300, d.targetMs)
        assertEquals(Reason.FOREGROUND, d.reason)
    }

    @Test
    fun musicOrNavigationKeepsZeroDelay() {
        val d =
            VideoLipSyncPolicy.decide(
                "com.google.android.apps.maps",
                listOf("com.spotify.music"),
                audioToCar = true,
                configuredMs = 300,
            )
        assertEquals(0, d.targetMs)
        assertEquals(Reason.NON_VIDEO_FOREGROUND, d.reason)

        val unknownFg = VideoLipSyncPolicy.decide(null, listOf("com.spotify.music"), audioToCar = true, configuredMs = 300)
        assertEquals(0, unknownFg.targetMs)
        assertEquals(Reason.NONE, unknownFg.reason)
        assertNull(unknownFg.pkg)
    }

    @Test
    fun noAudioToCarMeansNoDelay() {
        val d = VideoLipSyncPolicy.decide(yt, listOf(yt), audioToCar = false, configuredMs = 300)
        assertEquals(0, d.targetMs)
        assertEquals(Reason.NO_AUDIO, d.reason)
    }

    @Test
    fun zeroConfiguredMeansDisabled() {
        val d = VideoLipSyncPolicy.decide(yt, listOf(yt), audioToCar = true, configuredMs = 0)
        assertEquals(0, d.targetMs)
        assertEquals(Reason.DISABLED, d.reason)
    }

    @Test
    fun debugPropOverridesSetting() {
        assertEquals(420 to Source.DEBUG_PROP, VideoLipSyncPolicy.resolveConfigured(300, 420))
        assertEquals(300 to Source.SETTING, VideoLipSyncPolicy.resolveConfigured(300, null))
        assertEquals(600 to Source.SETTING, VideoLipSyncPolicy.resolveConfigured(9999, null))
        assertEquals(0 to Source.DEBUG_PROP, VideoLipSyncPolicy.resolveConfigured(300, 0))
    }

    @Test
    fun debugPropsParse() {
        val none = VideoLipSyncDebugProps.fromProperties { null }
        assertNull(none.delayOverrideMs)
        assertEquals(0, none.ptsOffsetMs)

        val set =
            VideoLipSyncDebugProps.fromProperties(
                mapOf(
                    "debug.cardeck.video_delay_ms" to " 340 ",
                    "debug.cardeck.video_pts_offset_ms" to "200",
                )::get,
            )
        assertEquals(340, set.delayOverrideMs)
        assertEquals(200, set.ptsOffsetMs)

        val unset =
            VideoLipSyncDebugProps.fromProperties(
                mapOf(
                    "debug.cardeck.video_delay_ms" to "-1",
                    "debug.cardeck.video_pts_offset_ms" to "abc",
                )::get,
            )
        assertNull(unset.delayOverrideMs)
        assertEquals(0, unset.ptsOffsetMs)

        val clamped =
            VideoLipSyncDebugProps.fromProperties(
                mapOf(
                    "debug.cardeck.video_delay_ms" to "5000",
                    "debug.cardeck.video_pts_offset_ms" to "-9000",
                )::get,
            )
        assertEquals(VideoLipSyncDebugProps.MAX_DELAY_OVERRIDE_MS, clamped.delayOverrideMs)
        assertEquals(VideoLipSyncDebugProps.MIN_PTS_OFFSET_MS, clamped.ptsOffsetMs)
    }
}
