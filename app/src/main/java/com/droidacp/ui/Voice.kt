package com.droidacp.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droidacp.core.chat.SpeakableText

/**
 * Reads an agent's message aloud with Android's own voice (TextToSpeech), code skipped
 * ([SpeakableText]). One message at a time: [speaking] is its key while it reads. The voice
 * starts on first use; [shutdown] when the chat screen goes.
 */
class ReadAloud(context: Context, private val onProblem: (String) -> Unit) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var waiting: Pair<Long, String>? = null

    var speaking by mutableStateOf<Long?>(null)
        private set

    /** Reads [markdown] as message [key], or stops if that's the one reading. */
    fun toggle(key: Long, markdown: String) {
        if (speaking == key) {
            stop()
            return
        }
        val text = SpeakableText.of(markdown)
        if (text.isBlank()) {
            onProblem("Nothing to read: that message is only code.")
            return
        }
        speaking = key
        if (ready) say(key, text) else start(key, text)
    }

    fun stop() {
        waiting = null
        tts?.stop()
        speaking = null
    }

    fun shutdown() {
        waiting = null
        tts?.shutdown()
        tts = null
        ready = false
        speaking = null
    }

    private fun start(key: Long, text: String) {
        waiting = key to text
        if (tts != null) return // starting already
        tts = TextToSpeech(context) { status ->
            main.post {
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    tts?.setOnUtteranceProgressListener(progress)
                    waiting?.let { (k, t) -> say(k, t) }
                } else {
                    tts?.shutdown()
                    tts = null
                    speaking = null
                    onProblem("This device has no text-to-speech voice. Android's Settings › Text-to-speech output can add one.")
                }
                waiting = null
            }
        }
    }

    private fun say(key: Long, text: String) {
        val engine = tts ?: return
        // The voice and speed chosen in the settings, as they are now.
        ReadAloudPrefs.apply(context, engine)
        val pieces = SpeakableText.chunks(text, TextToSpeech.getMaxSpeechInputLength() - 100)
        pieces.forEachIndexed { i, piece ->
            val id = if (i == pieces.lastIndex) "read-$key-end" else "read-$key-$i"
            val queued = engine.speak(piece, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
            if (queued == TextToSpeech.ERROR) {
                speaking = null
                onProblem("The text-to-speech voice couldn't read that.")
                return
            }
        }
    }

    // On the voice's own thread: back to the main one.
    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
            main.post { if (utteranceId == "read-$speaking-end") speaking = null }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            main.post { if (utteranceId?.startsWith("read-$speaking-") == true) speaking = null }
        }
    }
}

/**
 * Speech to text into the message box, from a tap to the next ([start], [stop]): Android's
 * recognizer listens again after each pause, so a long message can be said in parts, until the
 * user taps again, or after six quiet stretches in a row (about half a minute of silence). Each
 * part heard goes to [onText]; [onEnd] when it's over, with a problem to show if one ended it.
 * Needs the microphone permission.
 */
class Dictation(context: Context, private val onText: (String) -> Unit, private val onEnd: (problem: String?) -> Unit) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var stopping = false
    private var quiet = 0

    // Punctuation and capitals from the recognizer (Android 13 and later). Google's gives them
    // only on the device, so it's asked to listen there; a device without the language pack
    // answers with a language error, and then it listens the plain way, as before.
    private var formatting = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    var listening by mutableStateOf(false)
        private set

    /** What's being heard now, before it's final. */
    var partial by mutableStateOf("")
        private set

    fun start() {
        if (listening) return
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        listening = true
        stopping = false
        quiet = 0
        partial = ""
        r.startListening(intent())
    }

    /** The second tap: what was said so far still comes, then it ends. */
    fun stop() {
        if (!listening || stopping) return
        stopping = true
        recognizer?.stopListening()
        // In case the recognizer never answers.
        main.postDelayed({ if (stopping) end(null) }, 3000)
    }

    fun destroy() {
        main.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        listening = false
        stopping = false
        partial = ""
    }

    private fun intent(): Intent {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        if (formatting && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
        }
        return intent
    }

    private fun again() {
        if (!listening || stopping) return
        if (quiet >= MAX_QUIET) {
            end(null)
            return
        }
        // A moment's pause, or some recognizers answer "busy".
        main.postDelayed({ if (listening && !stopping) recognizer?.startListening(intent()) }, 150)
    }

    private fun end(problem: String?) {
        main.removeCallbacksAndMessages(null)
        recognizer?.cancel()
        listening = false
        stopping = false
        partial = ""
        onEnd(problem)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        }

        override fun onResults(results: Bundle?) {
            if (!listening) return // after it ended (a cancel's late answer)
            val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
            partial = ""
            if (heard.isNullOrEmpty()) quiet++ else {
                quiet = 0
                onText(heard)
            }
            if (stopping) end(null) else again()
        }

        override fun onError(error: Int) {
            if (!listening) return
            partial = ""
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    quiet++
                    if (stopping) end(null) else again()
                }
                SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    if (stopping) end(null) else {
                        quiet++
                        again()
                    }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> end("DroidACP may not use the microphone. Android's Settings › Apps › DroidACP › Permissions can allow it.")
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                    end("Speech recognition couldn't reach its service. Check the connection and try again.")
                SpeechRecognizer.ERROR_AUDIO -> end("The microphone couldn't be used. Another app may be using it.")
                // No on-device language pack for the punctuation: listen the plain way.
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT ->
                    if (formatting && !stopping) {
                        formatting = false
                        again()
                    } else {
                        end("Speech recognition doesn't have this language.")
                    }
                else -> end("Speech recognition stopped (error $error).")
            }
        }
    }

    companion object {
        private const val MAX_QUIET = 6

        /** Whether this device can listen in the app; if not, Android's own speech screen. */
        fun available(context: Context): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

        /** Android's own speech screen, for one message, with no permission of the app's. */
        fun screenIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say your message")
    }
}
