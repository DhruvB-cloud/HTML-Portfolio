package app.checkout

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts mirror mode after the phone reboots (if it was on). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && Store.mirrorOn) {
            // Android 14+ doesn't allow starting a microphone service at boot; there the app must be opened once.
            runCatching { WakeWordService.start(context) }
        }
    }
}
