package io.github.shaonialife.cardeck.preview

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.shaonialife.cardeck.SessionController
import io.github.shaonialife.cardeck.capture.PreviewGate
import io.github.shaonialife.cardeck.launcher.VirtualLauncher

/**
 * DEBUG: `am broadcast -n io.github.shaonialife.cardeck/.preview.PreviewStatusReceiver`
 * → result data `owned=<bool> busy=<bool> preview=<bool>`. owned = dieser App-Prozess hält
 * Launcher-Displays. preview-8t.sh wertet CarPlay-Displays als verwaist, wenn owned=false,
 * busy=false und kein gültiger Retention-Snapshot existiert (z. B. nach am force-stop, wenn
 * das System den Prozess sofort neu startet).
 */
class PreviewStatusReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val owned = VirtualLauncher.appDisplayId >= 0 || VirtualLauncher.dockDisplayId >= 0
        val busy = SessionController.isBusyForPreview()
        resultData = "owned=$owned busy=$busy preview=${PreviewGate.isActive}"
        resultCode = 1
    }
}
