package io.github.shaonialife.cardeck.bt

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import io.github.shaonialife.cardeck.BuildConfig

/**
 * Zusatzprobe (Debug-only): BMW-Mikro systemweit nutzbar machen – HFP halten (`debug.cardeck.keep_hfp`) und
 * SCO **ohne Anruf** öffnen, indem das Kommunikationsgerät auf BT-SCO gesetzt wird. Danach nehmen Apps mit
 * VOICE_COMMUNICATION/Diktat das Auto-Mikro. Auslösen per (root) `am start-foreground-service` mit
 * [ACTION_ON]/[ACTION_OFF] auf CarPlayService. Release-Builds ignorieren die Aktionen.
 */
object ScoMicPolicy {
    const val ACTION_ON = "io.github.shaonialife.cardeck.action.DEBUG_SCO_ON"
    const val ACTION_OFF = "io.github.shaonialife.cardeck.action.DEBUG_SCO_OFF"

    /** Wir haben das Kommunikationsgerät gesetzt (prozessgebunden – beim Sitzungsende wieder lösen, Review C2). */
    @Volatile
    var scoSetByUs = false
        private set

    /** Nur wenn wir SCO gesetzt haben: zurücknehmen. @return Logzeile oder null. */
    fun clearIfSet(context: Context): String? {
        if (!scoSetByUs) return null
        scoSetByUs = false
        runCatching { (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).clearCommunicationDevice() }
        return "CALL: SCO-Debug beim Sitzungsende zurückgenommen (clearCommunicationDevice)"
    }

    fun indexOfSco(types: List<Int>): Int? = types.indexOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).takeIf { it >= 0 }

    fun typeName(type: Int): String =
        when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bt_sco"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bt_a2dp"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "builtin_mic"
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "remote_submix"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "ble"
            AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
            else -> "type$type"
        }

    fun inputSummary(types: List<Int>): String = "inputs=[" + types.joinToString(",") { typeName(it) } + "]"

    /** @return Logzeile (CALL … + Readback). */
    fun apply(
        context: Context,
        on: Boolean,
    ): String {
        if (!BuildConfig.DEBUG) return "CALL: SCO-Debugaktion nur im Debug-Build"
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val result =
            if (on) {
                val devices = am.availableCommunicationDevices
                val idx = indexOfSco(devices.map { it.type })
                if (idx == null) {
                    "kein BT-SCO-Gerät verfügbar (HFP verbunden? keep_hfp=${HfpPolicy.keepHfp()})"
                } else {
                    val ok = am.setCommunicationDevice(devices[idx])
                    if (ok) scoSetByUs = true
                    "setCommunicationDevice(bt_sco)=$ok"
                }
            } else {
                am.clearCommunicationDevice()
                scoSetByUs = false
                "clearCommunicationDevice()"
            }
        val route = am.communicationDevice?.type?.let { typeName(it) } ?: "none"
        val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS).map { it.type }
        return HfpPolicy.callLogLine(CallStateLogger.hfpState, CallStateLogger.scoState, route) +
            " action=${if (on) "SCO_ON" else "SCO_OFF"} $result mode=${am.mode} ${inputSummary(inputs)}"
    }
}
