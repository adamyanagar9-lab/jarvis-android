package com.jarvis.assistant.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.jarvis.assistant.core.JarvisEventBus
import java.util.Locale

/**
 * Manages multilingual Android SpeechRecognizer with partial transcripts,
 * voice-activity level streaming, and clean error reporting.
 * Always dispatches SpeechRecognizer calls onto the Main Looper as required by Android.
 */
class SpeechRecognitionManager(private val context: Context) {

    interface Listener {
        fun onReady()
        fun onPartial(text: String)
        fun onFinalResult(text: String)
        fun onTimeoutOrNoMatch()
        fun onError(code: Int, message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var activeListener: Listener? = null
    private var isListening = false

    fun startListening(languagePref: String, listener: Listener) {
        mainHandler.post {
            stopInternal()
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                listener.onError(-1, "No Speech Recognition service available on this device.")
                return@post
            }

            activeListener = listener
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    listener.onReady()
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    // Normalize typical SpeechRecognizer rmsdB (-2..10+) to 0..1
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1f)
                    JarvisEventBus.emitAudioLevel(norm)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                    JarvisEventBus.emitAudioLevel(0f)
                }

                override fun onError(error: Int) {
                    isListening = false
                    JarvisEventBus.emitAudioLevel(0f)
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listener.onTimeoutOrNoMatch()
                        else -> listener.onError(error, mapError(error))
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    JarvisEventBus.emitAudioLevel(0f)
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull()?.trim().orEmpty()
                    if (best.isBlank()) {
                        listener.onTimeoutOrNoMatch()
                    } else {
                        listener.onFinalResult(best)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val partial = matches?.firstOrNull()?.trim().orEmpty()
                    if (partial.isNotBlank()) {
                        JarvisEventBus.emitPartialTranscript(partial)
                        listener.onPartial(partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                // Give user natural pause room before cutting off
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1700L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)

                val langTag = resolveRecognitionLocale(languagePref)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)

                // Android 14 (API 34+): enable automatic Hindi <-> English switching in one conversation
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    (languagePref == "auto" || languagePref == "bilingual_hi_en")
                ) {
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, "high_precision")
                    putStringArrayListExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                        arrayListOf("en-IN", "hi-IN")
                    )
                }
            }

            try {
                sr.startListening(intent)
            } catch (e: Exception) {
                isListening = false
                listener.onError(-2, "Failed to start speech recognizer: ${e.message}")
            }
        }
    }

    fun stopListening() {
        mainHandler.post { stopInternal() }
    }

    private fun stopInternal() {
        isListening = false
        JarvisEventBus.emitAudioLevel(0f)
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
        activeListener = null
    }

    private fun resolveRecognitionLocale(pref: String): String {
        return when (pref.lowercase()) {
            "bilingual_hi_en" -> "hi-IN" // Google hi-IN handles both Hindi and common English seamlessly
            "auto", "" -> {
                val sys = Locale.getDefault().toLanguageTag()
                if (sys.startsWith("en") || sys.startsWith("hi")) "en-IN" else sys
            }
            else -> pref
        }
    }

    private fun mapError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error"
        SpeechRecognizer.ERROR_CLIENT -> "Speech client interrupted"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission missing"
        SpeechRecognizer.ERROR_NETWORK -> "Network error during speech recognition"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout during speech recognition"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy"
        SpeechRecognizer.ERROR_SERVER -> "Speech recognition server error"
        else -> "Speech error ($code)"
    }
}
