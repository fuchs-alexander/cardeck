package io.github.shaonialife.cardeck.input

import android.content.Context
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.shaonialife.cardeck.media.MediaListenerService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object AssistantMusicAndroid {
    fun createScope(
        context: Context,
        active: () -> Boolean,
        route: () -> Any?,
        commit: (Long, Any, () -> Unit) -> Boolean,
        dump: () -> String?,
        log: (String) -> Unit,
    ): AssistantMusicPauseScope =
        AssistantMusicPauseScope(
            ownerFactory = {
                AssistantMusicPauseOwner(
                    sessions = {
                        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                        manager
                            .getActiveSessions(MediaListenerService.componentName(context))
                            .map { AssistantMusicAndroidController(it, log) }
                    },
                    active = active,
                    route = route,
                    inCall = {
                        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
                        when (mode) {
                            AudioManager.MODE_NORMAL -> false
                            AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL,
                            AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_CALL_SCREENING,
                            -> true
                            else -> null
                        }
                    },
                    userVersion = AssistantMediaUserIntent::version,
                    commit = commit,
                    now = SystemClock::elapsedRealtime,
                    sleep = Thread::sleep,
                    log = log,
                )
            },
            noVoice = {
                try {
                    val uid = context.packageManager.getApplicationInfo(ClaudeAssistantTaskRelay.CLAUDE, 0).uid
                    val parsed = dump()?.let { ClaudeAssistantTasks.parse(it, uid) }
                    parsed?.complete == true && parsed.assistIds.isEmpty()
                } catch (error: Exception) {
                    log("ASSIST: 无法确认启动中止时无语音 阶段=安全回滚检查 异常类型=${error.javaClass.simpleName}")
                    false
                }
            },
            presence = { task ->
                try {
                    val parsed = dump()?.let { ClaudeAssistantTasks.parse(it, task.uid) }
                    if (parsed == null) AssistantVoicePresence.UNKNOWN else ClaudeAssistantTasks.presence(parsed, task)
                } catch (error: Exception) {
                    log("ASSIST: 语音任务检查失败 阶段=结束观察 异常类型=${error.javaClass.simpleName}")
                    AssistantVoicePresence.UNKNOWN
                }
            },
            schedule = { poll, expire ->
                val executor =
                    Executors.newScheduledThreadPool(2) { r ->
                        Thread(r, "assistant-music-watch").apply { isDaemon = true }
                    }
                val closed = AtomicBoolean(false)
                val polling = AtomicReference<ScheduledFuture<*>?>()
                val deadline = AtomicReference<ScheduledFuture<*>?>()
                val close = {
                    if (closed.compareAndSet(false, true)) {
                        polling.get()?.cancel(false)
                        deadline.get()?.cancel(false)
                        executor.shutdown()
                    }
                }
                val future =
                    executor.scheduleWithFixedDelay({
                        if (!closed.get() && !poll()) {
                            close()
                        }
                    }, 1000L, 1000L, TimeUnit.MILLISECONDS)
                polling.set(future)
                deadline.set(
                    executor.schedule({
                        if (!closed.get()) {
                            try {
                                expire()
                            } finally {
                                close()
                            }
                        }
                    }, 300_000L, TimeUnit.MILLISECONDS),
                )
                AutoCloseable { close() }
            },
            log = log,
        )
}

internal class AssistantMusicAndroidController(
    private val controller: MediaController,
    private val log: (String) -> Unit = {},
) : AssistantMusicController {
    override val token: Any get() = controller.sessionToken
    override val packageName: String get() = controller.packageName

    private fun snapshot(
        state: PlaybackState?,
        info: MediaController.PlaybackInfo?,
    ): AssistantMusicState? =
        state?.let {
            AssistantMusicState(
                token,
                info?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL,
                when (it.state) {
                    PlaybackState.STATE_PLAYING -> AssistantMusicPlayback.PLAYING
                    PlaybackState.STATE_PAUSED -> AssistantMusicPlayback.PAUSED
                    else -> AssistantMusicPlayback.OTHER
                },
            )
        }

    override fun state(): AssistantMusicState? = snapshot(controller.playbackState, controller.playbackInfo)

    override fun observe(listener: (AssistantMusicState?) -> Unit): AutoCloseable {
        fun emit(read: () -> AssistantMusicState?) {
            val value =
                try {
                    read()
                } catch (error: Exception) {
                    log("ASSIST: 媒体回调读取异常 阶段=媒体状态 异常类型=${error.javaClass.simpleName}")
                    null
                }
            listener(value)
        }
        val callback =
            object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    emit { snapshot(state, controller.playbackInfo) }
                }

                override fun onAudioInfoChanged(info: MediaController.PlaybackInfo?) {
                    emit { snapshot(controller.playbackState, info) }
                }

                override fun onSessionDestroyed() {
                    listener(null)
                }
            }
        controller.registerCallback(callback, Handler(Looper.getMainLooper()))
        return AutoCloseable { controller.unregisterCallback(callback) }
    }

    override fun pause() = controller.transportControls.pause()

    override fun play() = controller.transportControls.play()
}
