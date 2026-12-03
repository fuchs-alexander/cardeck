package io.github.shaonialife.cardeck.input

import android.view.KeyEvent
import io.github.shaonialife.cardeck.SessionController
import io.github.shaonialife.cardeck.launcher.GridActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class AssistantMediaUserIntentWiringTest {
    @Test
    fun huAndDashboardEntryPointsBothRevokeResumeBeforeDispatch() {
        val before = AssistantMediaUserIntent.version()
        SessionController.dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
        assertEquals(before + 1, AssistantMediaUserIntent.version())
        val activity = Robolectric.buildActivity(GridActivity::class.java).get()
        val dispatch =
            GridActivity::class.java
                .getDeclaredMethod("dispatchMediaKey", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
        dispatch.invoke(activity, KeyEvent.KEYCODE_MEDIA_NEXT)
        assertEquals(before + 2, AssistantMediaUserIntent.version())
    }
}
