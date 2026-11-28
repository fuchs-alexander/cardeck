package io.github.shaonialife.cardeck.ui

/**
 * Wie der Handy-Bildschirm während einer CarPlay-Sitzung behandelt wird (reine Logik, unit-getestet).
 *
 * Hintergrund (2026-11-28, OnePlus 8T / LineageOS 24 / Android 17): Mit
 * `DisplayManagerFlags.separate_timeouts=true` ignoriert `LogicalDisplayMapper` das Flag
 * `FLAG_OWN_DISPLAY_GROUP` – alle CarPlay-Displays landen in der Standard-Displaygruppe 0.
 * Schläft das Handy-Panel (Timeout/Ein-Aus-Taste), schläft die ganze Gruppe und das Bild im
 * Auto friert ein. Dann gilt automatisch der „kopflose“ Betrieb: Bildschirm-Timeout auf Maximum
 * (System bleibt wach) + Panel per DisplayControl aus (Akku/Wärme/keine Fehl-Touches).
 */
object PhoneScreenPolicy {
    data class Plan(
        /** Bildschirm-Timeout während der Sitzung auf Maximum (System bleibt wach). */
        val stayAwake: Boolean,
        /** Handy-Panel per DisplayControl ausschalten (System bleibt wach). */
        val panelOff: Boolean,
        /** true = von der Displaygruppen-Erkennung erzwungen, nicht von den Nutzer-Einstellungen. */
        val forced: Boolean,
        /** Touch auf dem abgeschalteten Panel ignorieren (Gruppe 0 = kopfloser Betrieb, unabhängig von den Prefs). */
        val headlessLock: Boolean = false,
    )

    private val displayInfoRegex =
        Regex("""DisplayInfo\{"(CarPlay[A-Za-z]*)", displayId (\d+), displayGroupId (-?\d+)""")

    /** displayId → displayGroupId aller CarPlay-Displays aus `dumpsys display`. */
    fun carPlayDisplayGroups(dumpsysDisplay: String): Map<Int, Int> =
        displayInfoRegex
            .findAll(dumpsysDisplay)
            .associate { it.groupValues[2].toInt() to it.groupValues[3].toInt() }

    /** true = mindestens ein CarPlay-Display in Gruppe 0; null = keine CarPlay-Displays gefunden. */
    fun carPlayInDefaultGroup(dumpsysDisplay: String): Boolean? {
        val groups = carPlayDisplayGroups(dumpsysDisplay)
        if (groups.isEmpty()) return null
        return groups.values.any { it == DEFAULT_DISPLAY_GROUP }
    }

    fun plan(
        alwaysOnPref: Boolean,
        screenOffPref: Boolean,
        inDefaultGroup: Boolean?,
    ): Plan =
        if (inDefaultGroup == true) {
            Plan(stayAwake = true, panelOff = true, forced = !(alwaysOnPref && screenOffPref), headlessLock = true)
        } else {
            Plan(stayAwake = alwaysOnPref, panelOff = screenOffPref, forced = false)
        }

    /**
     * Watchdog-Kick (`requestDisplayPower(vd, ON)`) nur für Displays außerhalb der Gruppe 0:
     * in Gruppe 0 würde er die ganze Gruppe wecken und damit das Handy-Panel wieder einschalten.
     * Unbekannte Gruppe (Reflection-Fehler) → bisheriges Verhalten (kicken).
     */
    fun shouldWatchdogKick(displayGroupId: Int?): Boolean = displayGroupId != DEFAULT_DISPLAY_GROUP

    enum class PanelTouch { WAKE, IGNORE }

    /**
     * Touch auf dem Handy-Panel: Im kopflosen Modus (Handy in der Schublade) weckt ein Touch das
     * abgeschaltete Panel NICHT – der Dim-Vorhang schluckt ihn (keine Fehl-Touches in Apps).
     * Ausweg: Ein/Aus-Taste (SCREEN_OFF hebt die Sperre auf, zweiter Druck schaltet normal ein)
     * oder Sitzungsende.
     */
    fun panelTouch(
        panelOffByUs: Boolean,
        headlessLock: Boolean,
    ): PanelTouch = if (panelOffByUs && headlessLock) PanelTouch.IGNORE else PanelTouch.WAKE

    /**
     * HU bricht ab (VideoSender.onEnded): Handy nur schlafen legen, wenn keine Wiederverbindung mehr
     * erwartet wird. Im Retention-Zustand (Wiederverbindung läuft) bleibt es wach – sonst hängt im
     * Doze der WLAN-Beitritt (8T 23:25:32 belegt). Ende der Retention legt es dann schlafen.
     */
    fun sleepOnCarSideEnd(retentionActive: Boolean): Boolean = !retentionActive

    const val DEFAULT_DISPLAY_GROUP = 0
}
