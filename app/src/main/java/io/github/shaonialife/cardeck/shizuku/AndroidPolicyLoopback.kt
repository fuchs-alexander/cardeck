package io.github.shaonialife.cardeck.shizuku

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper

/**
 * Hidden framework APIs are deliberately confined to the UID-2000 helper.
 * No createAudioRecordSink (Java fixedVolume), privileged-playback opt-in, or volume API.
 */
@SuppressLint("MissingPermission", "WrongConstant")
internal class AndroidPolicyLoopback(
    private val context: Context,
) : PolicyLoopbackCapture.Platform {
    private val callbacks = HandlerThread("cardeck-policy")
    private val manager = AudioManager::class.java.getConstructor(Context::class.java).newInstance(context)
    private val policyClass = mediaClass("audiopolicy.AudioPolicy")
    private var policy: Any? = null
    private var record: AudioRecord? = null

    override fun register(request: PolicyLoopbackCapture.Request): String {
        callbacks.start()
        val ruleType = mediaClass("audiopolicy.AudioMixingRule")
        val ruleBuilder = mediaClass("audiopolicy.AudioMixingRule\$Builder").getConstructor().newInstance()
        request.usages.forEach { usage ->
            call(
                ruleBuilder,
                "addMixRule",
                arrayOf(Int::class.javaPrimitiveType!!, Any::class.java),
                1,
                AudioAttributes.Builder().setUsage(usage).build(),
            )
        }
        val mixType = mediaClass("audiopolicy.AudioMix")
        val mixBuilder =
            mediaClass("audiopolicy.AudioMix\$Builder")
                .getConstructor(ruleType)
                .newInstance(call(ruleBuilder, "build"))
        call(mixBuilder, "setRouteFlags", arrayOf(Int::class.javaPrimitiveType!!), request.routeFlags)
        call(
            mixBuilder,
            "setFormat",
            arrayOf(AudioFormat::class.java),
            format(request.sampleRate, AudioFormat.CHANNEL_OUT_STEREO),
        )
        val mix = checkNotNull(call(mixBuilder, "build"))
        val policyBuilder =
            mediaClass("audiopolicy.AudioPolicy\$Builder").getConstructor(Context::class.java).newInstance(context)
        call(policyBuilder, "setLooper", arrayOf(Looper::class.java), callbacks.looper)
        call(policyBuilder, "addMix", arrayOf(mixType), mix)
        val createdPolicy = checkNotNull(call(policyBuilder, "build"))
        policy = createdPolicy // Keep ownership even if Binder registration throws after accepting.
        val status =
            AudioManager::class.java
                .getMethod("registerAudioPolicy", policyClass)
                .invoke(manager, createdPolicy) as Int
        check(status == 0) { "Policy registration=$status" }
        return call(mix, "getRegistration") as String
    }

    override fun createRecord(
        address: String,
        sampleRate: Int,
    ) {
        val attributes = AudioAttributes.Builder()
        call(attributes, "setInternalCapturePreset", arrayOf(Int::class.javaPrimitiveType!!), 8)
        call(attributes, "addTag", arrayOf(String::class.java), "addr=$address")
        val builder =
            AudioRecord
                .Builder()
                .setBufferSizeInBytes(32768)
                .setAudioFormat(format(sampleRate, AudioFormat.CHANNEL_IN_STEREO))
        call(builder, "setContext", arrayOf(Context::class.java), context)
        call(builder, "setAudioAttributes", arrayOf(AudioAttributes::class.java), attributes.build())
        val created = builder.build()
        record = created
        check(created.state == AudioRecord.STATE_INITIALIZED && created.sampleRate == sampleRate) {
            "Policy loopback recorder not initialized at $sampleRate"
        }
    }

    override fun startRecord() {
        val created = checkNotNull(record)
        created.startRecording()
        check(created.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Policy loopback not recording" }
    }

    override fun read(pcm: ByteArray): Int = checkNotNull(record).read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)

    override fun releaseRecord() {
        record?.let {
            runCatching {
                if (it.state == AudioRecord.STATE_INITIALIZED) it.stop()
            }.onFailure { error -> System.err.println("POLICY record stop: $error; releasing recorder") }
            it.release()
            record = null
        }
    }

    override fun unregister() {
        policy?.let {
            AudioManager::class.java.getMethod("unregisterAudioPolicy", policyClass).invoke(manager, it)
            val binder =
                Class
                    .forName("android.os.ServiceManager")
                    .getMethod("getService", String::class.java)
                    .invoke(null, "audio")
            val service =
                mediaClass("IAudioService\$Stub")
                    .getMethod("asInterface", IBinder::class.java)
                    .invoke(null, binder)
            call(checkNotNull(service) { "AudioService unavailable during policy cleanup" }, "waitForAudioHandlerBarrier")
            policy = null
        }
        callbacks.quitSafely()
    }

    override fun awaitRouteRemoval() {
        awaitAudioRouteQuiescence(
            noMixes = {
                val mixes = AudioManager::class.java.getMethod("getRegisteredPolicyMixes").invoke(manager) as List<*>
                mixes.isEmpty()
            },
        )
    }

    private fun format(
        rate: Int,
        channels: Int,
    ): AudioFormat =
        AudioFormat
            .Builder()
            .setSampleRate(rate)
            .setChannelMask(channels)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()

    private fun mediaClass(name: String): Class<*> = Class.forName("android.media.$name")

    private fun call(
        target: Any,
        name: String,
        types: Array<Class<*>> = emptyArray(),
        vararg args: Any,
    ): Any? =
        target.javaClass
            .getMethod(name, *types)
            .apply { isAccessible = true }
            .invoke(target, *args)
}
