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
    fun nativeRegistrationReceivesOnlyMediaGameNavigationLoopbackPcm16StereoAndNoPrivilegedOptIn() {
        PolicyManager.registered = null
        val platform = AndroidPolicyLoopback(ApplicationProvider.getApplicationContext())
        try {
            startRealOwnerWithFrameworkRules(platform)
            val policy = PolicyManager.registered
            assertNotNull("Native registration never received a policy", policy)
            assertEquals(false, call(policy!!, "isFocusPolicy"))
            assertEquals(false, call(policy, "hasFocusListener"))
            val config = call(policy, "getConfig")
            val mixes = call(config, "getMixes") as List<*>
            assertEquals(1, mixes.size)
            val mix = mixes.single()!!
            val address = call(mix, "getRegistration") as String
            assertNotEquals("0", address)
            assertTrue(address.isNotEmpty())
            assertEquals(2, call(mix, "getRouteFlags"))
            val format = call(mix, "getFormat") as AudioFormat
            assertEquals(44100, format.sampleRate)
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, format.encoding)
            assertEquals(AudioFormat.CHANNEL_OUT_STEREO, format.channelMask)
            val rule = call(mix, "getRule")
            assertEquals(false, call(rule, "allowPrivilegedMediaPlaybackCapture"))
            val criteria = call(rule, "getCriteria") as List<*>
            assertEquals(listOf(1, 12, 14), criteria.map { (call(call(it!!, "getAudioAttributes"), "getUsage") as Int) }.sorted())
            // Same-dimension usage rules are alternatives, with no UID/capture-preset intersection.
            assertEquals(listOf(1, 1, 1), criteria.map { call(it!!, "getRule") })
        } finally {
            // Test owns its platform thread; no test-only teardown API in production.
            val field = AndroidPolicyLoopback::class.java.getDeclaredField("callbacks").apply { isAccessible = true }
            (field.get(platform) as HandlerThread).quitSafely()
        }
    }

    @Test
    fun realFrameworkRuleMatchesNavigationButNotCallsAlarmsNotificationsSonificationOrAssistant() {
        PolicyManager.registered = null
        val platform = AndroidPolicyLoopback(ApplicationProvider.getApplicationContext())
        try {
            startRealOwnerWithFrameworkRules(platform)
            val mixes = call(call(checkNotNull(PolicyManager.registered), "getConfig"), "getMixes") as List<*>
            val rule = call(mixes.single()!!, "getRule")
            val affects =
                rule.javaClass
                    .getDeclaredMethod("isAffectingUsage", Int::class.javaPrimitiveType)
                    .apply { isAccessible = true }
            // Hand-derived whitelist; exercises the framework rule, not a local fake matcher.
            for (usage in 0..16) {
                assertEquals(
                    "usage=$usage (2=call, 4=alarm, 5=notification, 13=sonification, 16=assistant)",
                    usage == 1 || usage == 12 || usage == 14,
                    affects.invoke(rule, usage),
                )
            }
        } finally {
            val field = AndroidPolicyLoopback::class.java.getDeclaredField("callbacks").apply { isAccessible = true }
            (field.get(platform) as HandlerThread).quitSafely()
        }
    }

    private fun startRealOwnerWithFrameworkRules(platform: AndroidPolicyLoopback) {
        // Keep owner selection and real Android rule/mix/policy builders in the exercised path.
        // Only native recorder startup is omitted in this rule-config test (tested separately).
        val registrationOnly =
            object : PolicyLoopbackCapture.Platform by platform {
                override fun createRecord(
                    address: String,
                    sampleRate: Int,
                ) = Unit

                override fun startRecord() = Unit
            }
        PolicyLoopbackCapture(registrationOnly) {}.start(44100)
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
