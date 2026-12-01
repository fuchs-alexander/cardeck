package io.github.shaonialife.cardeck.shizuku

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.HandlerThread
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ClassName
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [AndroidPolicyLoopbackTest.PolicyManager::class])
class AndroidPolicyLoopbackTest {
    @Test
    fun unavailableNativeMixQueryCannotBeTreatedAsSuccessfulRouteRemoval() {
        val platform = AndroidPolicyLoopback(ApplicationProvider.getApplicationContext())
        // Android 14's framework lacks getRegisteredPolicyMixes; do not map that to an empty list.
        assertThrows(ReflectiveOperationException::class.java) { platform.awaitRouteRemoval() }
    }

    @Test
    fun manualRecorderUsesSourceEightAndDynamicTagWithoutJavaFixedVolume() {
        val platform = AndroidPolicyLoopback(ApplicationProvider.getApplicationContext())
        try {
            platform.createRecord("dynamic-policy-17", 44100)
            val field = AndroidPolicyLoopback::class.java.getDeclaredField("record").apply { isAccessible = true }
            val created = field.get(platform) as? AudioRecord
            assertNotNull("Native recorder was not created", created)
            val record = created!!
            assertEquals(8, record.audioSource)
            assertEquals(44100, record.sampleRate)
            assertEquals(2, record.channelCount)
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, record.audioFormat)
            val attributes = call(record, "getAudioAttributes") as AudioAttributes
            assertEquals(setOf("addr=dynamic-policy-17"), call(attributes, "getTags"))
            val fixed = AudioRecord::class.java.getDeclaredField("mIsSubmixFullVolume").apply { isAccessible = true }
            assertFalse("Must not enable Java fixedVolume bookkeeping", fixed.getBoolean(record))
        } finally {
            platform.releaseRecord()
        }
    }

    // Exercise the real hidden rule/mix/policy builders; only the external Binder registration is replaced.
    @Test
    fun nativeRegistrationReceivesOnlyMediaGameLoopbackPcm16StereoAndNoPrivilegedOptIn() {
        PolicyManager.registered = null
        val platform = AndroidPolicyLoopback(ApplicationProvider.getApplicationContext())
        try {
            val address = platform.register(PolicyLoopbackCapture.Request(listOf(1, 14), 2, 44100))
            assertNotEquals("0", address)
            assertTrue(address.isNotEmpty())
            val policy = PolicyManager.registered
            assertNotNull("Native registration never received a policy", policy)
            val config = call(policy!!, "getConfig")
            val mixes = call(config, "getMixes") as List<*>
            assertEquals(1, mixes.size)
            val mix = mixes.single()!!
            assertEquals(address, call(mix, "getRegistration"))
            assertEquals(2, call(mix, "getRouteFlags"))
            val format = call(mix, "getFormat") as AudioFormat
            assertEquals(44100, format.sampleRate)
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, format.encoding)
            assertEquals(AudioFormat.CHANNEL_OUT_STEREO, format.channelMask)
            val rule = call(mix, "getRule")
            assertEquals(false, call(rule, "allowPrivilegedMediaPlaybackCapture"))
            val criteria = call(rule, "getCriteria") as List<*>
            assertEquals(listOf(1, 14), criteria.map { (call(call(it!!, "getAudioAttributes"), "getUsage") as Int) }.sorted())
            assertEquals(listOf(1, 1), criteria.map { call(it!!, "getRule") })
        } finally {
            // Test owns its platform thread; no test-only teardown API in production.
            val field = AndroidPolicyLoopback::class.java.getDeclaredField("callbacks").apply { isAccessible = true }
            (field.get(platform) as HandlerThread).quitSafely()
        }
    }

    @Implements(AudioManager::class)
    class PolicyManager : ShadowAudioManager() {
        @Implementation
        override fun registerAudioPolicy(
            @ClassName("android.media.audiopolicy.AudioPolicy") policy: Any,
        ): Int {
            registered = policy
            policy.javaClass.getMethod("setRegistration", String::class.java).invoke(policy, "native-policy-17")
            return 0
        }

        companion object {
            var registered: Any? = null
        }
    }

    companion object {
        private fun call(
            target: Any,
            method: String,
        ): Any = target.javaClass.getMethod(method).invoke(target)!!
    }
}
