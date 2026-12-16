package app.checkout

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

/** Text-to-speech and one-shot speech recognition. Call everything from the main thread. */
class Voice(private val context: Context, private val onListening: (Boolean) -> Unit) {
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null

    class Heard(val alternatives: List<String>, val error: Int? = null) {
        val text get() = alternatives.firstOrNull().orEmpty()
        fun any(re: Regex) = alternatives.any { re.containsMatchIn(it) }
    }

    val canListen get() = SpeechRecognizer.isRecognitionAvailable(context)

    suspend fun init(): Boolean = suspendCancellableCoroutine { cont ->
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val locale = Locale.forLanguageTag(Store.lang)
                if (engine.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) engine.setLanguage(Locale.ENGLISH)
            }
            if (cont.isActive) cont.resume(status == TextToSpeech.SUCCESS)
        }
        tts = engine
    }

    /** Speak and return when finished (with a time limit, as some engines never report "done"). */
    suspend fun speak(text: String) {
        val engine = tts ?: return
        val finished = withTimeoutOrNull(3000L + text.length * 120L) {
            suspendCancellableCoroutine<Unit> { cont ->
                val id = UUID.randomUUID().toString()
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { if (utteranceId == id && cont.isActive) cont.resume(Unit) }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { if (utteranceId == id && cont.isActive) cont.resume(Unit) }
                })
                if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR && cont.isActive) cont.resume(Unit)
                cont.invokeOnCancellation { engine.stop() }
            }
        }
        if (finished == null) engine.stop()
    }

    /** Listen for one phrase. Returns empty alternatives on silence or a recoverable error. */
    suspend fun listen(): Heard {
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        val heard = suspendCancellableCoroutine { cont ->
            fun done(h: Heard) { onListening(false); if (cont.isActive) cont.resume(h) }
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = onListening(true)
                override fun onResults(results: Bundle?) =
                    done(Heard(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.filter { it.isNotBlank() } ?: emptyList()))
                override fun onError(error: Int) = done(Heard(emptyList(), error))
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Store.lang)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            r.startListening(intent)
            cont.invokeOnCancellation { runCatching { r.cancel() }; onListening(false) }
        }
        when (heard.error) {
            // A stuck recognizer: start fresh next time.
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> { r.destroy(); recognizer = null; delay(500) }
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> delay(2000)
            null -> {}
            else -> delay(150)
        }
        return heard
    }

    fun stop() { tts?.stop(); runCatching { recognizer?.cancel() } }

    fun release() {
        tts?.shutdown(); tts = null
        recognizer?.destroy(); recognizer = null
    }
}
