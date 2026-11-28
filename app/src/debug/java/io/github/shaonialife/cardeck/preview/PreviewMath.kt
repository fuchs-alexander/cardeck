package io.github.shaonialife.cardeck.preview

/**
 * Reine Hilfsfunktionen der Debug-Vorschau (Unit-Tests in `src/testDebug`).
 */
object PreviewMath {
    /** Kleinste Ausgabegröße (wie SessionController: 320×180). */
    const val MIN_W = 320
    const val MIN_H = 180

    /** Ausgabegröße: gerade (H.264-/Compositor-Konvention), mindestens 320×180. */
    fun outputSize(
        requestedW: Int,
        requestedH: Int,
    ): Pair<Int, Int> {
        val w = (requestedW.coerceAtLeast(MIN_W) / 2) * 2
        val h = (requestedH.coerceAtLeast(MIN_H) / 2) * 2
        return w to h
    }

    /** Dock-Dichte wie SessionController (Basis 1160×540@420dpi, Kurzseite skaliert). */
    fun dockDensity(
        w: Int,
        h: Int,
    ): Int = (420f * minOf(w, h) / 540f).toInt().coerceIn(120, 1680)

    /** CarPlay*-Display-IDs aus `dumpsys display` (eindeutig, sortiert). */
    fun carPlayDisplayIds(dumpsys: String): List<Int> =
        Regex("\"CarPlay[A-Za-z]+\", displayId (\\d+)")
            .findAll(dumpsys)
            .map { it.groupValues[1].toInt() }
            .toSortedSet()
            .toList()

    /**
     * View-Koordinate (MotionEvent) → Car-Koordinate im Ausgaberaster W×H.
     * Die SurfaceView füllt die View; der Puffer ist per setFixedSize W×H.
     */
    fun toCar(
        viewCoord: Float,
        viewSize: Int,
        outSize: Int,
    ): Int {
        if (viewSize <= 0 || outSize <= 0) return 0
        val v = (viewCoord * outSize / viewSize).toInt()
        return v.coerceIn(0, outSize - 1)
    }
}
