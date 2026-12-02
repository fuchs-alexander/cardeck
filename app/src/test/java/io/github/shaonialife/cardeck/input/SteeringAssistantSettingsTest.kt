package io.github.shaonialife.cardeck.input

import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import io.github.shaonialife.cardeck.launcher.settings.MiscPanelFragment
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class SteeringAssistantSettingsTest {
    @Test
    fun miscPanelWiresBothChoicesAndRestoresSelection() {
        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        SteeringAssistantPrefs.setEnabled(activity, false)
        val fragment = MiscPanelFragment()
        activity.supportFragmentManager
            .beginTransaction()
            .add(android.R.id.content, fragment)
            .commitNow()

        fun button(name: String): TextView {
            val id = activity.resources.getIdentifier(name, "id", activity.packageName)
            assertNotEquals("missing $name", 0, id)
            return fragment.requireView().findViewById(id)
        }
        val on = button("btnSteeringAssistantAndroid")
        val off = button("btnSteeringAssistantOff")
        assertTrue(off.isSelected)
        assertFalse(on.isSelected)
        on.performClick()
        assertTrue(SteeringAssistantPrefs.enabled(activity))
        assertTrue(on.isSelected)
        activity.supportFragmentManager
            .beginTransaction()
            .detach(fragment)
            .commitNow()
        activity.supportFragmentManager
            .beginTransaction()
            .attach(fragment)
            .commitNow()
        assertTrue(button("btnSteeringAssistantAndroid").isSelected)
        button("btnSteeringAssistantOff").performClick()
        assertFalse(SteeringAssistantPrefs.enabled(activity))
        controller.pause().stop().destroy()
    }
}
