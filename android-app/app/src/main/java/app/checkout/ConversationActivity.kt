package app.checkout

import android.app.NotificationManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import app.checkout.core.Stylist
import app.checkout.core.StylistException
import app.checkout.core.StylistHost
import app.checkout.core.Verdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface Msg {
    data class Bot(val text: String) : Msg
    data class Me(val text: String, val photo: ImageBitmap? = null) : Msg
    data class Sys(val text: String) : Msg
    data class Card(val verdict: Verdict) : Msg
}

class SessionUi {
    val msgs = mutableStateListOf<Msg>()
    var cameraOn by mutableStateOf(false)
    var countdown by mutableIntStateOf(0)
    var hint by mutableStateOf("")
    var status by mutableStateOf("")
    var listening by mutableStateOf(false)
}

/**
 * One hands-free outfit check. Opened by the wake word (or "Test now"): takes the photo, then talks with you
 * until you say "thank you bye", and closes. The wake-word service is paused while this is open.
 */
class ConversationActivity : ComponentActivity() {
    private val ui = SessionUi()
    private lateinit var voice: Voice
    private lateinit var camera: LifecycleCameraController
    @Volatile private var active = true
    private var lastActivity = SystemClock.elapsedRealtime()
    private var lastThumb: ByteArray? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getSystemService(NotificationManager::class.java).cancel(WakeWordService.WAKE_ID)
        WakeWordService.pause(this)

        voice = Voice(this) { ui.listening = it }
        camera = LifecycleCameraController(this).apply {
            cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
            setEnabledUseCases(CameraController.IMAGE_CAPTURE)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        }
        setContent { CheckoutTheme { SessionScreen(ui, camera) } }
        lifecycleScope.launch { runSession() }
    }

    override fun onDestroy() {
        active = false
        voice.stop(); voice.release()
        WakeWordService.resume(this)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- the conversation
    private suspend fun runSession() {
        if (!voice.init()) ui.msgs += Msg.Sys("Text-to-speech isn't available on this phone.")
        if (!voice.canListen) {
            say("Speech recognition isn't available. Please install or update the Google app.")
            return close()
        }
        val key = Store.apiKey
        if (key.isBlank()) {
            say("Please open the Checkout app and add your API key in settings first.")
            return close()
        }
        val stylist = Stylist(key, host, Store.effort)

        val first = photo(waitForClick = false) ?: return close()
        val now = SimpleDateFormat("EEEE d MMMM, h:mm a", Locale.ENGLISH).format(Date())
        if (!converse { stylist.send("[It is $now. The user just said \"click\" in front of the mirror and this is their outfit photo. Greet them briefly and start asking your questions.]", first) }) return

        while (active) {
            val heard = voice.listen()
            if (!active) return
            if (heard.alternatives.isEmpty()) {
                if (idleTooLong()) return close()
                continue
            }
            lastActivity = SystemClock.elapsedRealtime()
            val text = heard.text
            val words = text.trim().split(Regex("\\s+")).size
            when {
                heard.any(BYE_RE) && words <= 6 -> { ui.msgs += Msg.Me(text); return goodbye() }
                heard.any(CLICK_RE) && words <= 4 -> {
                    val p = photo(waitForClick = false) ?: continue
                    if (!converse { stylist.send("Here's my outfit now.", p) }) return
                }
                else -> {
                    ui.msgs += Msg.Me(text)
                    if (!converse { stylist.send(text) }) return
                }
            }
        }
    }

    /** Runs a Claude turn off the main thread. Returns false if the session ended meanwhile. */
    private suspend fun converse(block: () -> Unit): Boolean {
        ui.status = "Thinking…"
        try {
            withContext(Dispatchers.IO) { block() }
        } catch (e: StylistException) {
            say(e.message ?: "Something went wrong.")
        } finally {
            ui.status = ""
        }
        return active
    }

    private val host = object : StylistHost {
        override fun say(text: String) = runBlocking(Dispatchers.Main) { this@ConversationActivity.say(text) }
        override fun takePhoto(reason: String): ByteArray =
            runBlocking(Dispatchers.Main) { photo(waitForClick = true) } ?: error("The session ended before a photo was taken.")
        override fun weather(place: String?): String = Weather.json(this@ConversationActivity, place)
        override fun wardrobe() = runBlocking(Dispatchers.Main) { Store.wardrobeForClaude() }
        override fun addToShoppingList(item: String, notes: String) = runBlocking(Dispatchers.Main) {
            Store.addTodo(item, notes, "shopping", "Checkout")
            ui.msgs += Msg.Sys("🛍️ Added “$item” to your shopping list")
        }
        override fun showVerdict(verdict: Verdict) = runBlocking(Dispatchers.Main) {
            ui.msgs += Msg.Card(verdict)
            Store.addHistory(verdict, lastThumb)
        }
        override fun isActive() = active
    }

    private suspend fun say(text: String) {
        ui.msgs += Msg.Bot(text)
        voice.speak(text)
        lastActivity = SystemClock.elapsedRealtime()
    }

    // ---------------------------------------------------------------- camera
    /** Shows the camera, optionally waits for "click", counts down 3-2-1 and returns a JPEG (or null if the session ended). */
    private suspend fun photo(waitForClick: Boolean): ByteArray? {
        ui.cameraOn = true
        camera.bindToLifecycle(this)
        try {
            if (waitForClick) {
                ui.hint = "Say “click” when you're ready"
                while (true) {
                    if (!active) return null
                    val heard = voice.listen()
                    if (heard.any(CLICK_RE)) break
                    if (heard.any(BYE_RE)) { goodbye(); return null }
                    if (heard.alternatives.isNotEmpty()) lastActivity = SystemClock.elapsedRealtime()
                    else if (idleTooLong()) { close(); return null }
                }
            } else {
                ui.hint = "Stand back so your whole outfit is in view"
                delay(800) // let the camera adjust exposure
            }
            ui.hint = ""
            for (i in 3 downTo 1) { ui.countdown = i; delay(1000) }
            ui.countdown = 0
            val bitmap = capture()
            val jpeg = Img.jpeg(bitmap, 1024)
            lastThumb = Img.jpeg(bitmap, 200, 75)
            ui.msgs += Msg.Me("", Img.bitmap(lastThumb!!)?.asImageBitmap())
            lastActivity = SystemClock.elapsedRealtime()
            return jpeg
        } catch (e: Exception) {
            say("Sorry, the camera didn't work.")
            return null
        } finally {
            ui.countdown = 0; ui.hint = ""
            ui.cameraOn = false
            camera.unbind()
        }
    }

    private suspend fun capture() = suspendCancellableCoroutine { cont ->
        camera.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val bmp = Img.rotate(image.toBitmap(), image.imageInfo.rotationDegrees)
                image.close()
                cont.resume(bmp)
            }
            override fun onError(exception: ImageCaptureException) = cont.resumeWithException(exception)
        })
    }

    // ---------------------------------------------------------------- ending
    private fun idleTooLong() = SystemClock.elapsedRealtime() - lastActivity > IDLE_MS

    private suspend fun goodbye() {
        active = false
        voice.stop()
        ui.msgs += Msg.Bot("Bye! Have a great day.")
        voice.speak("Bye! Have a great day.")
        close()
    }

    private fun close() { active = false; finish() }

    companion object {
        const val EXTRA_FROM_WAKE = "fromWake"
        private const val IDLE_MS = 4 * 60 * 1000L
        val CLICK_RE = Regex("\\b(click|clique|klik|cheese|snap|take (the |a |my )?(photo|picture|pic))\\b", RegexOption.IGNORE_CASE)
        val BYE_RE = Regex("\\b(thank(s| you)\\b.*\\b(bye|goodbye)|bye[\\s-]?bye|good ?bye|that'?s all|see you)\\b|^\\W*bye\\W*$", RegexOption.IGNORE_CASE)
    }
}
