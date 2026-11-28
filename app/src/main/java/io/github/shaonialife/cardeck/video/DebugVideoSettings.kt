package io.github.shaonialife.cardeck.video

import android.media.MediaCodecInfo.CodecProfileLevel
import io.github.shaonialife.cardeck.BuildConfig

internal class DebugVideoSettings private constructor(
    val size: Pair<Int, Int>?,
    val fps: Int,
    val profile: Int?,
    val level: Int,
) {
    fun geometry(
        reportedWidth: Int,
        reportedHeight: Int,
    ): Pair<Int, Int> = size ?: if (reportedWidth > 0 && reportedHeight > 0) reportedWidth to reportedHeight else 1440 to 540

    companion object {
        fun read(): DebugVideoSettings? {
            if (!BuildConfig.DEBUG) return null
            val getter =
                runCatching {
                    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                }.getOrNull()
            return fromProperties { runCatching { getter?.invoke(null, it) as? String }.getOrNull() }
        }

        fun fromProperties(get: (String) -> String?): DebugVideoSettings {
            fun property(key: String): String? = get("debug.cardeck.$key")?.trim()?.lowercase()

            val width = property("display_w")?.toIntOrNull()?.takeIf { it in 320..3840 && it % 2 == 0 }
            val height = property("display_h")?.toIntOrNull()?.takeIf { it in 180..3840 && it % 2 == 0 }
            val fps = property("display_fps")?.toIntOrNull()?.takeIf { it in 1..60 } ?: 30
            val profile =
                when (property("h264_profile")) {
                    "baseline" -> CodecProfileLevel.AVCProfileBaseline
                    "main" -> CodecProfileLevel.AVCProfileMain
                    "high" -> CodecProfileLevel.AVCProfileHigh
                    else -> null
                }
            val level =
                when (property("h264_level")) {
                    "3.0", "3" -> CodecProfileLevel.AVCLevel3
                    "3.1" -> CodecProfileLevel.AVCLevel31
                    "3.2" -> CodecProfileLevel.AVCLevel32
                    "4.1" -> CodecProfileLevel.AVCLevel41
                    "4.2" -> CodecProfileLevel.AVCLevel42
                    else -> CodecProfileLevel.AVCLevel4
                }
            return DebugVideoSettings(if (width != null && height != null) width to height else null, fps, profile, level)
        }
    }
}
