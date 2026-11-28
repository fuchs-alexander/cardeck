package io.github.shaonialife.cardeck.shizuku

/**
 * Auf einen laufenden Shizuku-Dienst warten (nur Hintergrund-Threads).
 *
 * Nach einem Handy-Neustart kann der ACL-Broadcast des Autos CarDeck starten, bevor Shizuku
 * läuft (Magisk-Autostart, Binder kommt verzögert). Ohne Shizuku gibt es weder virtuelle
 * Displays noch Touch – die Head-Unit bliebe schwarz. Gewartet wird nur bei NOT_RUNNING;
 * NOT_INSTALLED/UNAUTHORIZED ändern sich nicht von selbst.
 */
object ShizukuWait {
    const val AUTO_START_TIMEOUT_MS = 60_000L
    const val POLL_MS = 500L

    fun awaitReady(
        timeoutMs: Long,
        pollMs: Long,
        state: () -> ShizukuGate.State,
        sleep: (Long) -> Unit = { Thread.sleep(it) },
        now: () -> Long = { android.os.SystemClock.uptimeMillis() },
    ): ShizukuGate.State {
        val deadline = now() + timeoutMs
        var current = state()
        while (current == ShizukuGate.State.NOT_RUNNING && now() < deadline) {
            sleep(minOf(pollMs, deadline - now()))
            current = state()
        }
        return current
    }
}
