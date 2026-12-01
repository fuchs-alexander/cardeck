package io.github.shaonialife.cardeck.video

import io.github.shaonialife.cardeck.BuildConfig

/**
 * 视频唇同步延迟：何时生效、取多少（纯逻辑，便于单测）。
 *
 * 只在「视频应用活跃」时延迟画面——音乐/导航/桌面时延迟恒 0，触摸响应不受影响：
 *  - 视频应用在车机应用屏前台（[io.github.shaonialife.cardeck.launcher.VirtualLauncher.foregroundAppPackage]），或
 *  - 已知视频应用有**本机**（非 Remote/Connect）媒体会话处于 PLAYING，**且前台未知**
 *    （null）——前台是已知的非视频应用/桌面（如 YouTube 后台放着、地图在前台）时恒 0，
 *    触摸不为后台视频买单。
 * 且必须有音频送车机（没有车机音频时声音从手机出，延迟画面只会更不同步）。
 *
 * **默认值 300 ms 的来由（估算，未实测）**：声音相对 Android 播放时钟落后
 * ≈ lead 250 ms（`audio_phase_lead_ms`，RTP 时间戳超前车机相位）+ 车机音频缓冲 ~130 ms
 * + Submix/Capture/AAC 管道 ~20–50 ms ≈ 400–430 ms；画面落后 ≈ 编码 + Wi-Fi + 车机解码
 * ~50–100 ms。差值 ≈ 300–380 ms，取下沿 300 ms（宁可声音略晚：人对「声音晚于画面」
 * 的容忍度明显高于「声音早于画面」）。车上用 `debug.cardeck.video_delay_ms` 标定。
 */
object VideoLipSyncPolicy {
    const val SETTING_MIN_MS = 0
    const val SETTING_MAX_MS = 600
    const val SETTING_STEP_MS = 10
    const val DEFAULT_MS = 300

    /** 已知视频应用（包名）。音乐类不在此列——音乐延迟无所谓，不必牺牲触摸。 */
    val VIDEO_PACKAGES: Set<String> =
        setOf(
            // YouTube 及其补丁/替代客户端
            "com.google.android.youtube",
            "com.google.android.apps.youtube.kids",
            "app.morphe.android.youtube",
            "app.revanced.android.youtube",
            "app.rvx.android.youtube",
            "app.smarttube.fdroid",
            "org.smarttube.stable",
            "org.smarttube.beta",
            "com.teamsmart.videomanager.tv",
            "org.schabi.newpipe",
            "org.polymorphicshade.tubular",
            "com.github.libretube",
            // 通用播放器 / 流媒体
            "org.videolan.vlc",
            "is.xyz.mpv",
            "com.mxtech.videoplayer.ad",
            "com.netflix.mediaclient",
            "com.amazon.avod.thirdpartyclient",
            "com.disney.disneyplus",
            "tv.twitch.android.app",
            "de.swr.avp.ard",
            "com.zdf.android.mediathek",
        )

    /** 前台标记：车机侧是 CarDeck 自绘桌面/仪表盘（已知非视频，区别于 null = 前台未知）。 */
    const val LAUNCHER_FOREGROUND = "cardeck:launcher"

    enum class Reason { FOREGROUND, MEDIA_SESSION, NON_VIDEO_FOREGROUND, NONE, NO_AUDIO, DISABLED }

    enum class Source { SETTING, DEBUG_PROP }

    data class Decision(
        val targetMs: Int,
        val reason: Reason,
        val pkg: String?,
    )

    fun isVideoPackage(pkg: String?): Boolean = pkg != null && pkg in VIDEO_PACKAGES

    /** debug prop（已清洗）优先于设置项；设置项钳到 0–600。 */
    fun resolveConfigured(
        settingMs: Int,
        debugOverrideMs: Int?,
    ): Pair<Int, Source> =
        if (debugOverrideMs != null) {
            debugOverrideMs to Source.DEBUG_PROP
        } else {
            settingMs.coerceIn(SETTING_MIN_MS, SETTING_MAX_MS) to Source.SETTING
        }

    fun decide(
        foregroundPkg: String?,
        playingLocalPkgs: Collection<String>,
        audioToCar: Boolean,
        configuredMs: Int,
    ): Decision {
        if (configuredMs <= 0) return Decision(0, Reason.DISABLED, null)
        if (!audioToCar) return Decision(0, Reason.NO_AUDIO, null)
        if (isVideoPackage(foregroundPkg)) return Decision(configuredMs, Reason.FOREGROUND, foregroundPkg)
        // 已知非视频前台（应用或桌面）：后台视频会话不触发延迟
        if (foregroundPkg != null) return Decision(0, Reason.NON_VIDEO_FOREGROUND, foregroundPkg)
        val playing = playingLocalPkgs.firstOrNull { isVideoPackage(it) }
        if (playing != null) return Decision(configuredMs, Reason.MEDIA_SESSION, playing)
        return Decision(0, Reason.NONE, null)
    }
}

/**
 * 唇同步 debug 属性（仅 debug 包；release [read] 恒为空值）：
 *  - `debug.cardeck.video_delay_ms`：覆盖设置项（0–1000；空/负 = 用设置项），**实时**（≤1 s 生效）。
 *  - `debug.cardeck.video_pts_offset_ms`：只把 PTS 加偏移、不缓冲（-500–2000），**下次推流起效**
 *    ——用于单独验证「车机是否按 PTS 排期显示」。
 */
data class VideoLipSyncDebugProps(
    val delayOverrideMs: Int?,
    val ptsOffsetMs: Int,
) {
    companion object {
        const val MAX_DELAY_OVERRIDE_MS = 1000
        const val MIN_PTS_OFFSET_MS = -500
        const val MAX_PTS_OFFSET_MS = 2000
        private val NONE = VideoLipSyncDebugProps(null, 0)

        fun read(): VideoLipSyncDebugProps {
            if (!BuildConfig.DEBUG) return NONE
            val getter =
                runCatching {
                    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                }.getOrNull() ?: return NONE
            return fromProperties { runCatching { getter.invoke(null, it) as? String }.getOrNull() }
        }

        fun fromProperties(get: (String) -> String?): VideoLipSyncDebugProps {
            fun property(key: String): Int? =
                get("debug.cardeck.$key")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.toIntOrNull()

            val delay = property("video_delay_ms")?.takeIf { it >= 0 }?.coerceAtMost(MAX_DELAY_OVERRIDE_MS)
            val offset = property("video_pts_offset_ms")?.coerceIn(MIN_PTS_OFFSET_MS, MAX_PTS_OFFSET_MS) ?: 0
            return VideoLipSyncDebugProps(delay, offset)
        }
    }
}
