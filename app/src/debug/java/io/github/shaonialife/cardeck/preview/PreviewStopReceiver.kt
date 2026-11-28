package io.github.shaonialife.cardeck.preview

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.shaonialife.cardeck.SessionController

/** DEBUG: `am broadcast -n io.github.shaonialife.cardeck/.preview.PreviewStopReceiver` beendet die Vorschau. */
class PreviewStopReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val activity = PreviewActivity.current
        SessionController.appendLog("PREVIEW: Stop-Broadcast (aktiv=${activity != null})")
        activity?.stopPreview("broadcast")
    }
}
