package io.github.shaonialife.cardeck.capture

/**
 * Gegenseitiger Ausschluss zwischen der Debug-Vorschau (nur Debug-Sourceset, siehe
 * `src/debug/.../preview/`) und einer echten CarPlay-Sitzung. Beide nutzen dieselben
 * Singletons (VirtualLauncher, TouchRouter, virtuelle Displays).
 *
 * Regeln:
 * - Die Vorschau startet nur, wenn keine Sitzung läuft ([tryAcquire] mit `sessionBusy`).
 * - Eine startende Sitzung hat Vorrang: [preemptForSession] beendet eine laufende
 *   Vorschau sauber, bevor die Sitzung Displays aufbaut (im Auto zählt CarPlay).
 *
 * In Release-Builds registriert sich nie ein Halter; alle Aufrufe sind dann No-ops.
 */
object PreviewGate {
    /** Beendet die Vorschau vollständig (Displays frei, Touch zurückgesetzt). */
    fun interface Stopper {
        fun stop(reason: String)
    }

    private val lock = Any()

    @Volatile
    private var owner: Stopper? = null

    val isActive: Boolean
        get() = owner != null

    /**
     * Vorschau beanspruchen. [sessionBusy] wird unter der Sperre ausgewertet.
     * false = Sitzung aktiv oder bereits eine Vorschau aktiv.
     */
    fun tryAcquire(
        sessionBusy: () -> Boolean,
        stopper: Stopper,
    ): Boolean =
        synchronized(lock) {
            if (owner != null || sessionBusy()) {
                false
            } else {
                owner = stopper
                true
            }
        }

    /** Vorschau gibt die Sperre selbst frei (nur der eigene Halter). */
    fun release(stopper: Stopper) {
        synchronized(lock) {
            if (owner === stopper) owner = null
        }
    }

    /**
     * Von der Sitzung aufgerufen, bevor sie startet. Beendet eine laufende Vorschau
     * (synchron im Thread des Aufrufers). Gibt true zurück, wenn eine Vorschau lief.
     */
    fun preemptForSession(reason: String): Boolean {
        val stopper =
            synchronized(lock) {
                owner.also { owner = null }
            } ?: return false
        runCatching { stopper.stop(reason) }
        return true
    }
}
