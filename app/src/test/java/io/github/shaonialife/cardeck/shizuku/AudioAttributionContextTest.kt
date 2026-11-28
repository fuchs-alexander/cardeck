package io.github.shaonialife.cardeck.shizuku

import android.app.Application
import android.content.AttributionSource
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AudioAttributionContextTest {
    @Test
    fun rootUsesItsOwnUidPidAndPackage() {
        verifyIdentity(0, 28120, "root")
    }

    @Test
    fun shellUsesItsOwnUidPidAndPackage() {
        verifyIdentity(2000, 28121, "com.android.shell")
    }

    @Test(expected = IllegalStateException::class)
    fun nonPrivilegedProcessFailsClosedInsteadOfClaimingShellIdentity() {
        ShadowProcess.setUid(10182)
        AudioAttributionContext(ApplicationProvider.getApplicationContext<Application>())
    }

    private fun verifyIdentity(
        uid: Int,
        pid: Int,
        packageName: String,
    ) {
        ShadowProcess.setUid(uid)
        ShadowProcess.setPid(pid)
        val base =
            object : ContextWrapper(ApplicationProvider.getApplicationContext<Application>()) {
                override fun getDeviceId(): Int = 7

                override fun getAttributionSource(): AttributionSource = error("must not inherit base attribution")
            }
        val context = AudioAttributionContext(base)

        assertEquals(packageName, context.packageName)
        assertEquals(packageName, context.opPackageName)
        assertSame(context, context.applicationContext)
        assertEquals(0, context.deviceId)
        val attribution = context.attributionSource
        assertEquals(uid, attribution.uid)
        assertEquals(packageName, attribution.packageName)
        assertEquals(pid, AttributionSource::class.java.getMethod("getPid").invoke(attribution))
        assertSame(attribution, context.attributionSource)
    }
}
