package io.github.shaonialife.cardeck.video

import android.media.MediaCodecInfo.CodecProfileLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DebugVideoSettingsTest {
    @Test
    fun missingDisplayUsesLandscapeAndDefaultsTo30Fps() {
        val settings = DebugVideoSettings.fromProperties { null }
        assertEquals(1440 to 540, settings.geometry(0, 0))
        assertEquals(1412 to 654, settings.geometry(1412, 654))
        assertEquals(30, settings.fps)
        assertNull(settings.profile)
        assertEquals(CodecProfileLevel.AVCLevel4, settings.level)
    }

    @Test
    fun explicitGeometryAndCodecSettingsOverrideDefaults() {
        val settings =
            DebugVideoSettings.fromProperties(
                mapOf(
                    "debug.cardeck.display_w" to "1280",
                    "debug.cardeck.display_h" to "480",
                    "debug.cardeck.display_fps" to "25",
                    "debug.cardeck.h264_profile" to "baseline",
                    "debug.cardeck.h264_level" to "3.2",
                )::get,
            )
        assertEquals(1280 to 480, settings.geometry(1412, 654))
        assertEquals(25, settings.fps)
        assertEquals(CodecProfileLevel.AVCProfileBaseline, settings.profile)
        assertEquals(CodecProfileLevel.AVCLevel32, settings.level)
    }

    @Test
    fun incompleteGeometryAndInvalidCodecSettingsFallBack() {
        val settings =
            DebugVideoSettings.fromProperties(
                mapOf(
                    "debug.cardeck.display_w" to "1280",
                    "debug.cardeck.display_h" to "-1",
                    "debug.cardeck.display_fps" to "999",
                    "debug.cardeck.h264_profile" to "invalid",
                    "debug.cardeck.h264_level" to "invalid",
                )::get,
            )
        assertNull(settings.size)
        assertEquals(30, settings.fps)
        assertNull(settings.profile)
        assertEquals(CodecProfileLevel.AVCLevel4, settings.level)
    }
}
