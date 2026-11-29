package io.github.shaonialife.cardeck.bt

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Zusatzprobe: BMW-Mikro systemweit über HFP-SCO ohne Anruf (Diktat/AI-Tools). */
class ScoMicPolicyTest {
    @Test
    fun picksBluetoothScoAmongCommunicationDevices() {
        val types = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        assertEquals(1, ScoMicPolicy.indexOfSco(types))
        assertNull(ScoMicPolicy.indexOfSco(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)))
    }

    @Test
    fun inputSummaryNamesTypes() {
        assertEquals(
            "inputs=[builtin_mic,bt_sco]",
            ScoMicPolicy.inputSummary(listOf(AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)),
        )
        assertEquals("inputs=[]", ScoMicPolicy.inputSummary(emptyList()))
    }

    @Test
    fun routeNames() {
        assertEquals("bt_sco", ScoMicPolicy.typeName(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertEquals("speaker", ScoMicPolicy.typeName(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertEquals("type999", ScoMicPolicy.typeName(999))
    }

    @Test
    fun actionsAreDebugNamespaced() {
        assertEquals("io.github.shaonialife.cardeck.action.DEBUG_SCO_ON", ScoMicPolicy.ACTION_ON)
        assertEquals("io.github.shaonialife.cardeck.action.DEBUG_SCO_OFF", ScoMicPolicy.ACTION_OFF)
    }
}
