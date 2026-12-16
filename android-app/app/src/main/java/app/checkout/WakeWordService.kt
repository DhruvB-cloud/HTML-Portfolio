package app.checkout

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/**
 * Runs in the background like "OK Google": listens offline (Vosk, nothing leaves the phone) for the single
 * word "click". When it hears it, it releases the microphone and opens [ConversationActivity] over the lock screen.
 */
class WakeWordService : Service(), RecognitionListener {
    private val main = Handler(Looper.getMainLooper())
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speech: SpeechService? = null
    private var paused = false
    private var waking = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        state.value = "Starting…"
        ServiceCompat.startForeground(
            this, LISTEN_ID, listeningNotification(),
            if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
        )
        state.value = "Loading the offline voice model…"
        StorageService.unpack(this, "model-en-us", "model",
            { m -> model = m; startMic() },
            { e -> state.value = "Couldn't load the voice model: ${e.message}" })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> { paused = true; stopMic(); state.value = "Paused while you talk" }
            ACTION_RESUME -> { paused = false; waking = false; startMic() }
            ACTION_STOP -> { Store.mirrorOn = false; stopSelf() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        stopMic()
        model?.close(); model = null
        state.value = OFF
        super.onDestroy()
    }

    private fun startMic() {
        if (paused || speech != null) return
        val m = model ?: return
        try {
            recognizer = Recognizer(m, 16000f, """["click", "[unk]"]""")
            speech = SpeechService(recognizer, 16000f).also { it.startListening(this) }
            state.value = LISTENING
        } catch (e: Exception) {
            // Usually another app (a call, a voice recorder) has the microphone. Try again shortly.
            stopMic()
            state.value = "Microphone busy - retrying…"
            main.postDelayed({ startMic() }, 3000)
        }
    }

    private fun stopMic() {
        speech?.let { runCatching { it.stop() }; runCatching { it.shutdown() } }
        speech = null
        recognizer?.close(); recognizer = null
    }

    private fun check(hypothesis: String?, key: String) {
        val text = runCatching { JSONObject(hypothesis ?: "").optString(key) }.getOrDefault("")
        if (!waking && !paused && WAKE_RE.containsMatchIn(text)) {
            waking = true
            main.post { stopMic(); state.value = "Opening…"; wake() }
        }
    }

    override fun onPartialResult(hypothesis: String?) = check(hypothesis, "partial")
    override fun onResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onFinalResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onError(exception: Exception?) { stopMic(); main.postDelayed({ startMic() }, 3000) }
    override fun onTimeout() { stopMic(); startMic() }

    private fun wake() {
        val open = Intent(this, ConversationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(ConversationActivity.EXTRA_FROM_WAKE, true)
        // Works directly when "Display over other apps" is allowed (or the app is on screen)…
        if (Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(this)) runCatching { startActivity(open) }
        // …and the full-screen notification covers the locked / screen-off case otherwise.
        val pi = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, CheckoutApp.CH_WAKE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Outfit check")
            .setContentText("Tap if the check didn't open")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(WAKE_ID, n) }
        // If nothing opened the session within a minute, go back to listening.
        main.postDelayed({ if (waking && !paused) { waking = false; startMic() } }, 60_000)
    }

    private fun listeningNotification(): Notification {
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CheckoutApp.CH_LISTEN)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Mirror mode is on")
            .setContentText("Say \"click\" to check your outfit")
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(0, "Turn off", stop)
            .build()
    }

    companion object {
        const val LISTEN_ID = 1
        const val WAKE_ID = 2
        const val OFF = "Off"
        const val LISTENING = "Listening for \"click\""
        private const val ACTION_PAUSE = "pause"
        private const val ACTION_RESUME = "resume"
        private const val ACTION_STOP = "stop"
        private val WAKE_RE = Regex("\\bclick\\b")

        /** Shown on the home screen of the app. */
        val state = mutableStateOf(OFF)
        val running get() = state.value != OFF

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
        fun stop(context: Context) = context.stopService(Intent(context, WakeWordService::class.java))
        fun pause(context: Context) = send(context, ACTION_PAUSE)
        fun resume(context: Context) = send(context, ACTION_RESUME)
        private fun send(context: Context, action: String) {
            if (running) runCatching { context.startService(Intent(context, WakeWordService::class.java).setAction(action)) }
        }
    }
}
