package io.github.shaonialife.cardeck.bt

import android.bluetooth.BluetoothProfile
import io.github.shaonialife.cardeck.BuildConfig

/**
 * Spike H (2026-11-29, BMW G11): Debug-Schalter `debug.cardeck.keep_hfp` – HFP während CarPlay **nicht**
 * trennen, um Telefonie über das Auto zu testen. Standard aus (bisheriges „nur koppeln, nicht verbinden“).
 * Gilt für alle Trennpfade über [BtProfiles.disconnect]: BT-C vor RFCOMM, nach dem Koppeln in der App und
 * die Audio-Selbstreparatur. A2DP/LE-Audio werden weiterhin getrennt; der geräteweite Trenn-Fallback
 * (`BluetoothDevice.disconnect()`) entfällt, weil er HFP mitreißen würde. Release-Builds: immer aus.
 */
object HfpPolicy {
    const val PROPERTY = "debug.cardeck.keep_hfp"

    fun parse(value: String?): Boolean =
        when (value?.trim()?.lowercase()) {
            "1", "true", "on", "yes" -> true
            else -> false
        }

    fun fromProperties(get: (String) -> String?): Boolean = parse(get(PROPERTY))

    /** Debug-Build: Systemprop lesen (pro Aufruf, damit `setprop` ohne Neustart wirkt). */
    fun keepHfp(): Boolean {
        if (!BuildConfig.DEBUG) return false
        val getter =
            runCatching {
                Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            }.getOrNull()
        return fromProperties { runCatching { getter?.invoke(null, it) as? String }.getOrNull() }
    }

    fun profilesToDisconnect(
        connected: List<Int>,
        keepHfp: Boolean,
    ): List<Int> = if (keepHfp) connected.filter { it != BluetoothProfile.HEADSET } else connected

    fun allowDeviceLevelDisconnect(keepHfp: Boolean): Boolean = !keepHfp

    fun callLogLine(
        hfp: String,
        sco: String,
        route: String,
    ): String = "CALL hfp=$hfp sco=$sco route=$route"

    fun hfpStateName(state: Int): String =
        when (state) {
            BluetoothProfile.STATE_CONNECTED -> "connected"
            BluetoothProfile.STATE_CONNECTING -> "connecting"
            BluetoothProfile.STATE_DISCONNECTING -> "disconnecting"
            BluetoothProfile.STATE_DISCONNECTED -> "disconnected"
            else -> "state$state"
        }

    /** BluetoothHeadset.STATE_AUDIO_* (10/11/12). */
    fun scoStateName(state: Int): String =
        when (state) {
            12 -> "on"
            11 -> "connecting"
            10 -> "off"
            else -> "state$state"
        }
}
