package io.github.shaonialife.cardeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneScreenPolicyTest {
    // Auszug aus `dumpsys display` am OnePlus 8T (LineageOS 24 / Android 17), 2026-11-28
    private val dumpGroup0 =
        """
        mBaseDisplayInfo=DisplayInfo{"Eingebauter Bildschirm", displayId 0, displayGroupId 0, FLAG_SECURE, real 1080 x 2400
        mBaseDisplayInfo=DisplayInfo{"CarPlayDock", displayId 10, displayGroupId 0, FLAG_PRIVATE, FLAG_OWN_DISPLAY_GROUP, FLAG_ALWAYS_UNLOCKED, real 88 x 540
        mOverrideDisplayInfo=DisplayInfo{"CarPlayDock", displayId 10, displayGroupId 0, FLAG_PRIVATE
        mBaseDisplayInfo=DisplayInfo{"CarPlayApp", displayId 11, displayGroupId 0, FLAG_TRUSTED, FLAG_OWN_DISPLAY_GROUP, real 1821 x 1211
        mBaseDisplayInfo=DisplayInfo{"CarPlayMap", displayId 12, displayGroupId 0, FLAG_TRUSTED, FLAG_OWN_DISPLAY_GROUP, real 1265 x 1428
        """.trimIndent()

    private val dumpOwnGroups =
        """
        mBaseDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0, displayGroupId 0, FLAG_SECURE
        mBaseDisplayInfo=DisplayInfo{"CarPlayDock", displayId 3, displayGroupId 1, FLAG_PRIVATE
        mBaseDisplayInfo=DisplayInfo{"CarPlayApp", displayId 4, displayGroupId 1, FLAG_TRUSTED
        """.trimIndent()

    @Test
    fun parsesCarPlayDisplayGroups() {
        assertEquals(mapOf(10 to 0, 11 to 0, 12 to 0), PhoneScreenPolicy.carPlayDisplayGroups(dumpGroup0))
        assertEquals(mapOf(3 to 1, 4 to 1), PhoneScreenPolicy.carPlayDisplayGroups(dumpOwnGroups))
    }

    @Test
    fun detectsDefaultGroup() {
        assertEquals(true, PhoneScreenPolicy.carPlayInDefaultGroup(dumpGroup0))
        assertEquals(false, PhoneScreenPolicy.carPlayInDefaultGroup(dumpOwnGroups))
        assertNull(PhoneScreenPolicy.carPlayInDefaultGroup("nothing here"))
    }

    @Test
    fun defaultGroupForcesHeadless() {
        val plan = PhoneScreenPolicy.plan(alwaysOnPref = false, screenOffPref = false, inDefaultGroup = true)
        assertTrue(plan.stayAwake)
        assertTrue(plan.panelOff)
        assertTrue(plan.forced)
    }

    @Test
    fun ownGroupOrUnknownFollowsPrefs() {
        for (group in listOf(false, null)) {
            val off = PhoneScreenPolicy.plan(alwaysOnPref = false, screenOffPref = false, inDefaultGroup = group)
            assertFalse(off.stayAwake)
            assertFalse(off.panelOff)
            assertFalse(off.forced)
            val on = PhoneScreenPolicy.plan(alwaysOnPref = true, screenOffPref = true, inDefaultGroup = group)
            assertTrue(on.stayAwake)
            assertTrue(on.panelOff)
            assertFalse(on.forced)
        }
    }

    @Test
    fun watchdogKicksOnlyOutsideDefaultGroup() {
        assertFalse(PhoneScreenPolicy.shouldWatchdogKick(displayGroupId = 0))
        assertTrue(PhoneScreenPolicy.shouldWatchdogKick(displayGroupId = 2))
        // unbekannt (Reflection-Fehler) → bisheriges Verhalten beibehalten
        assertTrue(PhoneScreenPolicy.shouldWatchdogKick(displayGroupId = null))
    }
}

class PanelTouchPolicyTest {
    @Test
    fun headlessLock_ignoresTouchWhilePanelOff() {
        org.junit.Assert.assertEquals(
            PhoneScreenPolicy.PanelTouch.IGNORE,
            PhoneScreenPolicy.panelTouch(panelOffByUs = true, headlessLock = true),
        )
    }

    @Test
    fun withoutHeadlessLock_touchWakesPanel() {
        org.junit.Assert.assertEquals(
            PhoneScreenPolicy.PanelTouch.WAKE,
            PhoneScreenPolicy.panelTouch(panelOffByUs = true, headlessLock = false),
        )
    }

    @Test
    fun panelOn_touchIsNormalInteraction() {
        org.junit.Assert.assertEquals(
            PhoneScreenPolicy.PanelTouch.WAKE,
            PhoneScreenPolicy.panelTouch(panelOffByUs = false, headlessLock = true),
        )
    }
}

/**
 * Bug A (8T, 23:25:32): Nach HU-Abbruch legte `restorePhoneScreen(sleepIfCarSide=true)` das Handy sofort
 * schlafen, obwohl die Sitzung im Retention-Zustand auf Wiederverbindung wartete → WLAN-Beitritt hing,
 * BT danach „车机未就绪“. Schlafen erst, wenn keine Wiederverbindung mehr erwartet wird.
 */
class CarSideEndPolicyTest {
    @Test
    fun retentionActive_keepsPhoneAwake() {
        org.junit.Assert.assertFalse(PhoneScreenPolicy.sleepOnCarSideEnd(retentionActive = true))
    }

    @Test
    fun noRetention_sleepsLikeBefore() {
        org.junit.Assert.assertTrue(PhoneScreenPolicy.sleepOnCarSideEnd(retentionActive = false))
    }
}

/** 8T f8f8823 23:55:30: beide Prefs an → forced=false → Touch-Sperre wurde nie gesetzt. */
class HeadlessLockPlanTest {
    @Test
    fun defaultGroupLocksTouchEvenWhenPrefsAlreadyOn() {
        val plan = PhoneScreenPolicy.plan(alwaysOnPref = true, screenOffPref = true, inDefaultGroup = true)
        org.junit.Assert.assertFalse(plan.forced)
        org.junit.Assert.assertTrue(plan.headlessLock)
    }

    @Test
    fun ownGroupOrUnknownNeverLocks() {
        for (g in listOf(false, null)) {
            org.junit.Assert.assertFalse(PhoneScreenPolicy.plan(true, true, g).headlessLock)
        }
    }
}
