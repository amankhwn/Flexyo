package com.musheer360.swiftslate.flexyo

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

object JarvisTts {
    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private val main = Handler(Looper.getMainLooper())

    fun init(context: Context) {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            try { tts?.language = Locale("hi", "IN") } catch (_: Exception) { try { tts?.language = Locale.US } catch (_: Exception) {} }
            try {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { main.post { JarvisLive.onTtsDone() } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { main.post { JarvisLive.onTtsDone() } }
                    override fun onError(utteranceId: String?, errorCode: Int) { main.post { JarvisLive.onTtsDone() } }
                })
            } catch (_: Exception) {}
        }
    }

    fun speak(context: Context, text: String) {
        init(context)
        val t = text.replace(Regex("[*#`]+"), " ").replace(Regex("https?://\\S+"), " ").trim().take(900)
        if (t.isBlank()) { JarvisLive.onTtsDone(); return }
        val engine = tts ?: run { JarvisLive.onTtsDone(); return }
        if (!ready) { JarvisLive.onTtsDone(); return }
        try {
            val id = "flexyo-" + UUID.randomUUID().toString()
            JarvisLive.onTtsStarted()
            val r = engine.speak(t, TextToSpeech.QUEUE_FLUSH, null, id)
            if (r == TextToSpeech.ERROR) JarvisLive.onTtsDone()
        } catch (_: Exception) { JarvisLive.onTtsDone() }
    }

    fun stop() {
        try { tts?.stop() } catch (_: Exception) {}
        JarvisLive.onTtsDone()
    }
}

object JarvisLive {
    @Volatile var active: Boolean = false
    @Volatile var speaking: Boolean = false
    @Volatile var onListenRequested: (() -> Unit)? = null

    fun onTtsStarted() { speaking = true }
    fun onTtsDone() {
        if (!speaking && !active) return
        speaking = false
        if (active) {
            // small delay so mic doesn't catch tail audio
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (active && !speaking) onListenRequested?.invoke()
            }, 450)
        }
    }

    fun requestListenIfActive() {
        if (active && !speaking) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (active && !speaking) onListenRequested?.invoke()
            }, 350)
        }
    }
}

class JarvisSpeechInput(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private var recognizer: SpeechRecognizer? = null
    private val main = Handler(Looper.getMainLooper())

    fun start() {
        main.post {
            try {
                if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                    onError("Is device me speech recognition available nahi hai.")
                    return@post
                }
                stop()
                val r = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                recognizer = r
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                    override fun onPartialResults(partialResults: Bundle?) {
                        val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        if (t.isNotBlank()) onPartial(t)
                    }
                    override fun onResults(results: Bundle?) {
                        val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        if (t.isNotBlank()) onFinal(t) else onError("Aawaz clear nahi aayi, dobara bolo.")
                    }
                    override fun onError(error: Int) {
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH -> "NO_MATCH"
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "TIMEOUT"
                            SpeechRecognizer.ERROR_NETWORK -> "Network issue (voice)."
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout (voice)."
                            SpeechRecognizer.ERROR_AUDIO -> "Audio error."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mic permission nahi mili."
                            SpeechRecognizer.ERROR_CLIENT -> "CLIENT"
                            else -> "Voice input error ($error)."
                        }
                        onError(msg)
                    }
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Flexyo Jarvis sun raha hai...")
                }
                r.startListening(intent)
            } catch (e: Exception) {
                onError(e.message ?: "Voice start nahi ho paya")
            }
        }
    }

    fun stop() {
        main.post {
            try { recognizer?.stopListening() } catch (_: Exception) {}
            try { recognizer?.cancel() } catch (_: Exception) {}
            try { recognizer?.destroy() } catch (_: Exception) {}
            recognizer = null
        }
    }
}
