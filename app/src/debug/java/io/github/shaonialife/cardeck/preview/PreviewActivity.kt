package io.github.shaonialife.cardeck.preview

import android.app.Activity
import android.graphics.Point
import android.os.Bundle
import android.os.Looper
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import io.github.shaonialife.cardeck.SessionController
import io.github.shaonialife.cardeck.capture.PreviewGate
import io.github.shaonialife.cardeck.input.Contact
import io.github.shaonialife.cardeck.input.TouchRouter
import io.github.shaonialife.cardeck.launcher.VirtualLauncher
import io.github.shaonialife.cardeck.shizuku.CarInputClient
import io.github.shaonialife.cardeck.shizuku.Shell
import io.github.shaonialife.cardeck.shizuku.ShizukuGate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * DEBUG-Vorschau (nur Debug-Sourceset): echter Launcher + Dock + Compositor + virtuelle
 * Displays, ohne iAP2/RTSP/AirPlay/MFi. Der Compositor rendert statt in den Encoder in
 * die Surface dieser SurfaceView (Puffer W×H). Gedacht für ein scrcpy-Display
 * (`scrcpy --new-display=WxH/dpi`, dann `am start --display <id>`), siehe preview-8t.sh.
 *
 * Start:  am start --display <id> -n io.github.shaonialife.cardeck/.preview.PreviewActivity [--ei w 1440 --ei h 540]
 * Stopp:  am broadcast -n io.github.shaonialife.cardeck/.preview.PreviewStopReceiver
 *         oder Activity schließen / scrcpy beenden (Display weg → surfaceDestroyed).
 *
 * Lebensdauer = Lebensdauer der Surface: surfaceDestroyed beendet die Vorschau immer
 * vollständig und schließt die Activity (kein automatisches Neu-Attach).
 */
class PreviewActivity :
    Activity(),
    SurfaceHolder.Callback {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "preview-worker") }

    @Volatile
    private var outW = 0

    @Volatile
    private var outH = 0

    @Volatile
    private var attached = false

    @Volatile
    private var acquired = false

    private var savedFullLog = false
    private lateinit var surfaceView: SurfaceView

    private val stopper =
        PreviewGate.Stopper { reason ->
            log("PREVIEW: Stopp angefordert ($reason)")
            runTeardownAndWait(reason)
            runOnUiThread { if (!isFinishing) finish() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        SessionController.ensure(applicationContext)
        if (TouchRouter.logSink == null) TouchRouter.logSink = SessionController::appendLog
        if (VirtualLauncher.logSink == null) VirtualLauncher.logSink = SessionController::appendLog
        if (CarInputClient.logSink == null) CarInputClient.logSink = SessionController::appendLog
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val size = Point()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealSize(size)
        val reqW = intent.getIntExtra(EXTRA_W, 0).takeIf { it > 0 } ?: size.x
        val reqH = intent.getIntExtra(EXTRA_H, 0).takeIf { it > 0 } ?: size.y
        val (w, h) = PreviewMath.outputSize(reqW, reqH)
        outW = w
        outH = h
        log("PREVIEW: onCreate display=${display?.displayId} real=${size.x}x${size.y} → Ausgabe ${w}x$h")

        val gate = ShizukuGate.state(this)
        if (gate != ShizukuGate.State.READY) {
            refuse("Shizuku nicht bereit ($gate)")
            return
        }
        // Retention-Snapshot (Displays einer unterbrochenen Sitzung) nicht zerstören:
        // wiederherstellen → isBusyForPreview() = true → Vorschau verweigert.
        VirtualLauncher.restoreRetentionSnapshotIfValid(applicationContext)
        if (!PreviewGate.tryAcquire({ SessionController.isBusyForPreview() }, stopper)) {
            refuse(
                if (PreviewGate.isActive) "Vorschau läuft bereits" else "CarPlay-Sitzung aktiv/Retention – Vorschau verweigert",
            )
            return
        }
        acquired = true

        surfaceView = SurfaceView(this)
        surfaceView.holder.setFixedSize(w, h)
        surfaceView.holder.addCallback(this)
        surfaceView.setOnTouchListener { v, ev -> onPreviewTouch(v, ev) }
        setContentView(surfaceView)
    }

    private fun refuse(why: String) {
        log("PREVIEW: verweigert – $why")
        Toast.makeText(this, "Vorschau: $why", Toast.LENGTH_LONG).show()
        finish()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!acquired || attached) return
        val surface = holder.surface
        val w = outW
        val h = outH
        worker.execute {
            if (!acquired) return@execute
            savedFullLog = TouchRouter.fullLogEnabled
            TouchRouter.fullLogEnabled = true // nur im Speicher, für Touch-Belege
            TouchRouter.reset()
            TouchRouter.setCoordinateScale(w, h, w, h)
            VirtualLauncher.safeAreaRect = null
            VirtualLauncher.safeAreaDrawOutside = false
            CarInputClient.awaitReady(applicationContext, 3_000L)
            releaseResidualDisplays()
            val dpi = PreviewMath.dockDensity(w, h)
            log("PREVIEW: attach ${w}x$h dockDpi=$dpi (VDM aus)")
            attached = true
            val ok =
                runCatching {
                    VirtualLauncher.attach(
                        applicationContext,
                        surface,
                        w,
                        h,
                        dpi,
                        { line -> log(line) },
                        companionMac = "",
                    )
                }.getOrElse {
                    log("PREVIEW: attach-Ausnahme ${it.javaClass.simpleName}: ${it.message}")
                    false
                }
            log("PREVIEW: attach ${if (ok) "OK" else "FEHLGESCHLAGEN"} app=${VirtualLauncher.appDisplayId}")
            if (!ok) {
                teardownOnWorker("attach fehlgeschlagen")
                runOnUiThread { finish() }
            }
        }
    }

    override fun surfaceChanged(
        holder: SurfaceHolder,
        format: Int,
        width: Int,
        height: Int,
    ) {
        log("PREVIEW: surfaceChanged ${width}x$height (Ausgabe ${outW}x$outH)")
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Surface verschwindet (Activity zu, scrcpy-Display entfernt, Display-Wechsel):
        // Compositor muss vor der Rückkehr gestoppt sein.
        if (acquired) {
            PreviewGate.release(stopper)
            runTeardownAndWait("surfaceDestroyed")
        }
        if (!isFinishing) finish()
    }

    private fun onPreviewTouch(
        v: View,
        ev: MotionEvent,
    ): Boolean {
        if (!attached) return true
        val action = ev.actionMasked
        val upIndex =
            when (action) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> ev.actionIndex
                else -> -1
            }
        val cancel = action == MotionEvent.ACTION_CANCEL
        for (i in 0 until ev.pointerCount) {
            var x = PreviewMath.toCar(ev.getX(i), v.width, outW)
            val y = PreviewMath.toCar(ev.getY(i), v.height, outH)
            val down = !cancel && i != upIndex
            if (!down && x == 0 && y == 0) x = 1 // TouchRouter verwirft UP bei (0,0)
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN || !down) {
                log(
                    "PREVIEW: touch ${MotionEvent.actionToString(action)} id=${ev.getPointerId(i)} " +
                        "view=(${ev.getX(i).toInt()},${ev.getY(i).toInt()})/${v.width}x${v.height} → car=($x,$y)",
                )
            }
            TouchRouter.onContactAsync(applicationContext, Contact(ev.getPointerId(i), x, y, down))
        }
        return true
    }

    /**
     * Reste früherer Läufe freigeben (z. B. nach `am force-stop`: die Displays gehören
     * dem weiterlaufenden car_input-Prozess). VirtualLauncher.attach räumt nur Displays
     * auf, die die App über DisplayManager sieht – das private CarPlayDock fehlt dort.
     * Deshalb wie MainActivity per `dumpsys display`. Nur hier sicher: PreviewGate ist
     * gehalten, also läuft keine Sitzung, und ein Retention-Snapshot hätte den Start
     * bereits verweigert.
     */
    private fun releaseResidualDisplays() {
        val out = runCatching { Shell.exec("dumpsys display", 6_000L).output }.getOrNull() ?: return
        val ids = PreviewMath.carPlayDisplayIds(out)
        if (ids.isEmpty()) return
        val svc = CarInputClient.service
        ids.forEach { id ->
            val ok = runCatching { svc?.releaseDisplay(id) == true }.getOrDefault(false)
            log("PREVIEW: Rest-Display #$id freigegeben=$ok")
        }
    }

    /** Teardown auf dem Worker ausführen und (begrenzt) warten. */
    private fun runTeardownAndWait(reason: String) {
        val onMain = Looper.myLooper() == Looper.getMainLooper()
        val f = runCatching { worker.submit { teardownOnWorker(reason) } }.getOrNull() ?: return
        runCatching { f.get(if (onMain) 4_000L else 10_000L, TimeUnit.MILLISECONDS) }
            .onFailure { log("PREVIEW: Teardown-Warten abgebrochen (${it.javaClass.simpleName})") }
    }

    private fun teardownOnWorker(reason: String) {
        if (!acquired) return
        acquired = false
        val wasAttached = attached
        attached = false
        runCatching { if (wasAttached) VirtualLauncher.detach() }
            .onFailure { log("PREVIEW: detach-Ausnahme ${it.message}") }
        TouchRouter.reset()
        TouchRouter.setCoordinateScale(0, 0, 0, 0) // Faktor 1
        TouchRouter.fullLogEnabled = savedFullLog
        VirtualLauncher.safeAreaRect = null
        VirtualLauncher.safeAreaDrawOutside = false
        PreviewGate.release(stopper)
        log("PREVIEW: beendet ($reason), Displays freigegeben=$wasAttached")
    }

    /** Vom Stop-Broadcast. */
    fun stopPreview(reason: String) {
        Thread({ stopper.stop(reason) }, "preview-stop").start()
    }

    override fun onDestroy() {
        if (acquired) {
            PreviewGate.release(stopper)
            runTeardownAndWait("onDestroy")
        }
        if (current === this) current = null
        worker.shutdown()
        super.onDestroy()
    }

    private fun log(line: String) = SessionController.appendLog(line)

    companion object {
        const val EXTRA_W = "w"
        const val EXTRA_H = "h"

        @Volatile
        var current: PreviewActivity? = null
    }
}
