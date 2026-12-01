package io.github.shaonialife.cardeck.ui

import io.github.shaonialife.cardeck.ui.PowerKeyPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 8T 2026-12-01 09:26:39 (logs/2026-12-01_09-34-36_8t): Ein/Aus-Taste während CarPlay →
 * „Powering off display group due to power_button (groupId=0)“ → CarPlay-Displays 73/74/75 aus → Auto
 * schwarz, Abbruch 09:28:02. In Gruppe 0 schaltet die Taste künftig nur das Panel um, System bleibt wach.
 */
class PowerKeyPolicyTest {
    @Test
    fun panelOffPressMeansUserWantsPhone() {
        assertEquals(Action.WAKE_PANEL_ON, PowerKeyPolicy.onSystemSleep(streaming = true, defaultGroup = true, panelWasOffByUs = true))
    }

    @Test
    fun panelOnPressMeansLockButKeepCarPlay() {
        assertEquals(Action.WAKE_PANEL_OFF, PowerKeyPolicy.onSystemSleep(streaming = true, defaultGroup = true, panelWasOffByUs = false))
    }

    @Test
    fun noSessionOrOwnGroupKeepsNormalSleep() {
        assertEquals(Action.NONE, PowerKeyPolicy.onSystemSleep(streaming = false, defaultGroup = true, panelWasOffByUs = true))
        assertEquals(Action.NONE, PowerKeyPolicy.onSystemSleep(streaming = true, defaultGroup = false, panelWasOffByUs = false))
    }
}
