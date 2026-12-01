package io.github.shaonialife.cardeck.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoLipSyncControllerTest {
    private var fg: String? = null
    private var playing: List<String> = emptyList()
    private var audio = true
    private var setting = 300
    private var override: Int? = null
    private val logs = mutableListOf<String>()

    private fun controller() =
        VideoLipSyncController(
            settingMs = { setting },
            foregroundPkg = { fg },
            playingLocalPkgs = { playing },
            audioToCar = { audio },
            debugProps = { VideoLipSyncDebugProps(override, 0) },
            log = { logs += it },
        )

    @Test
    fun reEvaluatesAtMostOncePerIntervalAndLogsOnlyChanges() {
        val c = controller()
        assertEquals(0L, c.targetDelayUs(0))
        assertTrue(logs.isEmpty())

        fg = "app.morphe.android.youtube"
        assertEquals(0L, c.targetDelayUs(500)) // 节流中
        assertEquals(300_000L, c.targetDelayUs(1_000))
        assertEquals(1, logs.size)
        assertTrue(logs[0], logs[0].contains("app.morphe.android.youtube") && logs[0].contains("300ms"))

        c.targetDelayUs(2_000)
        assertEquals(1, logs.size)

        fg = "com.google.android.apps.maps"
        assertEquals(0L, c.targetDelayUs(3_000))
        assertEquals(2, logs.size)
        assertTrue(logs[1].contains("停用"))
    }

    @Test
    fun backgroundVideoSessionDoesNotDelayWhileMapsInForeground() {
        val c = controller()
        playing = listOf("app.morphe.android.youtube")
        assertEquals(300_000L, c.targetDelayUs(0)) // 前台未知 → 媒体会话兜底
        fg = "com.google.android.apps.maps"
        assertEquals(0L, c.targetDelayUs(1_000))
        assertTrue(logs.last(), logs.last().contains("停用") && logs.last().contains("NON_VIDEO_FOREGROUND"))
    }

    @Test
    fun debugOverrideWinsAndIsLiveAndLogged() {
        val c = controller()
        playing = listOf("org.smarttube.stable")
        assertEquals(300_000L, c.targetDelayUs(0))
        override = 420
        assertEquals(420_000L, c.targetDelayUs(1_000))
        assertTrue(logs.last().contains("debug.cardeck.video_delay_ms"))
        assertEquals(VideoLipSyncPolicy.Source.DEBUG_PROP, c.currentSource)
    }

    @Test
    fun failingInputsFallBackToNoDelay() {
        val c =
            VideoLipSyncController(
                settingMs = { error("prefs") },
                foregroundPkg = { error("x") },
                playingLocalPkgs = { error("y") },
                audioToCar = { error("z") },
                debugProps = { error("p") },
                log = { logs += it },
            )
        assertEquals(0L, c.targetDelayUs(0))
    }
}
