package io.github.shaonialife.cardeck.bt

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager

/**
 * Spike H: protokolliert jeden HFP-/SCO-Zustandswechsel als `CALL hfp=… sco=… route=…`
 * (Route = aktuelles Kommunikationsgerät des AudioManagers). Prozessweit einmal registriert.
 */
object CallStateLogger {
    @Volatile
    private var registered = false

    @Volatile
    private var hfp = "unknown"

    @Volatile
    private var sco = "off"

    val hfpState: String get() = hfp
    val scoState: String get() = sco

    fun register(
        context: Context,
        log: (String) -> Unit,
    ) {
        if (registered) return
        registered = true
        val app = context.applicationContext
        val receiver =
            object : BroadcastReceiver() {
                // BLUETOOTH_CONNECT hält die App; device.name ist zusätzlich per runCatching abgesichert
                @android.annotation.SuppressLint("MissingPermission")
                override fun onReceive(
                    ctx: Context,
                    intent: Intent,
                ) {
                    when (intent.action) {
                        BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED ->
                            hfp = HfpPolicy.hfpStateName(intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1))
                        BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED ->
                            sco = HfpPolicy.scoStateName(intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1))
                        else -> return
                    }
                    val device =
                        runCatching {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)?.name
                        }.getOrNull() ?: "?"
                    log(HfpPolicy.callLogLine(hfp, sco, route(app)) + " device=$device keep_hfp=${HfpPolicy.keepHfp()}")
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED)
            }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                app.registerReceiver(receiver, filter)
            }
        }.onFailure {
            registered = false
            log("CALL: Zustands-Logger nicht registriert: ${it.message}")
        }
    }

    private fun route(context: Context): String =
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val dev = am.communicationDevice ?: return@runCatching "none"
            when (dev.type) {
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bt_sco"
                android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
                android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
                android.media.AudioDeviceInfo.TYPE_BLE_HEADSET -> "ble"
                else -> "type${dev.type}"
            }
        }.getOrDefault("unknown")
}
