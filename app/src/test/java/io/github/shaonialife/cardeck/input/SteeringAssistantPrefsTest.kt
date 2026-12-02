package io.github.shaonialife.cardeck.input

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class SteeringAssistantPrefsTest {
    @Test
    fun defaultsOnAndExplicitOffPersists() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        assertTrue(SteeringAssistantPrefs.enabled(context))
        SteeringAssistantPrefs.setEnabled(context, true)
        assertTrue(SteeringAssistantPrefs.enabled(context))
        SteeringAssistantPrefs.setEnabled(context, false)
        assertFalse(SteeringAssistantPrefs.enabled(context))
    }
}
