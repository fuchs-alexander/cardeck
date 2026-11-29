package io.github.shaonialife.cardeck.bt

import android.bluetooth.BluetoothProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spike H: Debug-Schalter `debug.cardeck.keep_hfp` – HFP während CarPlay nicht trennen (Standard aus). */
class HfpPolicyTest {
    private val all = listOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP, BluetoothProfile.LE_AUDIO)

    @Test
    fun parseDefaultsOff() {
        for (v in listOf(null, "", "0", "false", "off", "nein")) assertFalse(v.toString(), HfpPolicy.parse(v))
        for (v in listOf("1", "true", "on", " TRUE ")) assertTrue(v, HfpPolicy.parse(v))
    }

    @Test
    fun fromPropertiesReadsKey() {
        assertTrue(HfpPolicy.fromProperties { if (it == "debug.cardeck.keep_hfp") "1" else null })
        assertFalse(HfpPolicy.fromProperties { null })
    }

    @Test
    fun keepHfpExcludesHeadsetOnly() {
        assertEquals(listOf(BluetoothProfile.A2DP, BluetoothProfile.LE_AUDIO), HfpPolicy.profilesToDisconnect(all, keepHfp = true))
        assertEquals(all, HfpPolicy.profilesToDisconnect(all, keepHfp = false))
    }

    @Test
    fun deviceLevelFallbackSkippedWhenKeepingHfp() {
        // BluetoothDevice.disconnect() würde auch HFP trennen
        assertFalse(HfpPolicy.allowDeviceLevelDisconnect(keepHfp = true))
        assertTrue(HfpPolicy.allowDeviceLevelDisconnect(keepHfp = false))
    }

    @Test
    fun callLogLineFormat() {
        assertEquals(
            "CALL hfp=connected sco=on route=bt_sco",
            HfpPolicy.callLogLine(hfp = "connected", sco = "on", route = "bt_sco"),
        )
    }

    @Test
    fun stateNames() {
        assertEquals("connected", HfpPolicy.hfpStateName(BluetoothProfile.STATE_CONNECTED))
        assertEquals("disconnected", HfpPolicy.hfpStateName(BluetoothProfile.STATE_DISCONNECTED))
        assertEquals("on", HfpPolicy.scoStateName(12)) // BluetoothHeadset.STATE_AUDIO_CONNECTED
        assertEquals("off", HfpPolicy.scoStateName(10)) // STATE_AUDIO_DISCONNECTED
        assertEquals("connecting", HfpPolicy.scoStateName(11))
    }
}
