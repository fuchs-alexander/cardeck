package io.github.shaonialife.cardeck.ui

/**
 * Ein/Aus-Taste während einer CarPlay-Sitzung, wenn die CarPlay-Displays in Displaygruppe 0 liegen
 * (Android 17, `separate_timeouts`): Der System-Schlaf würde die ganze Gruppe – also auch das Auto-Bild –
 * abschalten (8T 2026-12-01 09:26:39). Stattdessen System sofort wieder wecken und nur das Panel umschalten:
 * Panel war von uns aus → Nutzer will das Handy → Panel an; Panel war an → „Sperren“ → Panel wieder aus.
 * CarPlay läuft in beiden Fällen weiter (wie beim iPhone).
 */
object PowerKeyPolicy {
    enum class Action { NONE, WAKE_PANEL_ON, WAKE_PANEL_OFF }

    fun onSystemSleep(
        streaming: Boolean,
        defaultGroup: Boolean,
        panelWasOffByUs: Boolean,
    ): Action =
        when {
            !streaming || !defaultGroup -> Action.NONE
            panelWasOffByUs -> Action.WAKE_PANEL_ON
            else -> Action.WAKE_PANEL_OFF
        }
}
