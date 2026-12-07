package com.jarvis.assistant.tts

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.jarvis.assistant.core.JarvisEventBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Multilingual Text-to-Speech manager with script/language auto-selection,
 * long-text chunking, barge-in interruption, and speaking waveform animation.
 */
class JarvisTtsManager(context: Context) {

    private var tts: TextToSpeech? = null
    @Volatile
    private var ready = false

    private val pendingCallbacks = ConcurrentHashMap<String, () -> Unit>()
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var pulseJob: Job? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = (status == TextToSpeech.SUCCESS)
            if (ready) {
                tts?.setSpeechRate(0.97f)
                tts?.setPitch(0.89f)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        startSpeakingPulse()
                    }

                    override fun onDone(utteranceId: String?) {
                        val cb = utteranceId?.let { pendingCallbacks.remove(it) }
                        if (pendingCallbacks.isEmpty()) stopSpeakingPulse()
                        cb?.invoke()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        val cb = utteranceId?.let { pendingCallbacks.remove(it) }
                        if (pendingCallbacks.isEmpty()) stopSpeakingPulse()
                        cb?.invoke()
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        val cb = utteranceId?.let { pendingCallbacks.remove(it) }
                        if (pendingCallbacks.isEmpty()) stopSpeakingPulse()
                        cb?.invoke()
                    }
                })
            }
        }
    }

    fun speak(
        text: String,
        languageHint: String = "auto",
        mood: String = "classic_jarvis",
        preferredVoiceName: String = "",
        onComplete: (() -> Unit)? = null
    ) {
        val clean = sanitizeForSpeech(text)
        if (!ready || clean.isBlank()) {
            onComplete?.invoke()
            return
        }

        val engine = tts ?: run {
            onComplete?.invoke()
            return
        }

        val locale = detectLocale(clean, languageHint)
        val avail = engine.isLanguageAvailable(locale)
        if (avail >= TextToSpeech.LANG_AVAILABLE) {
            engine.language = locale
        } else {
            engine.language = Locale.UK.takeIf { engine.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE } ?: Locale.US
        }

        applyMovieJarvisVoiceAndMood(engine, locale, mood, preferredVoiceName)

        stopInternal(invokeCallbacks = false)

        val chunks = splitIntoChunks(clean, TextToSpeech.getMaxSpeechInputLength().coerceAtMost(2800))
        chunks.forEachIndexed { index, chunk ->
            val id = UUID.randomUUID().toString()
            if (index == chunks.lastIndex && onComplete != null) {
                pendingCallbacks[id] = onComplete
            }
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id)
            }
            engine.speak(chunk, mode, params, id)
        }
    }

    fun stop() {
        stopInternal(invokeCallbacks = true)
    }

    private fun stopInternal(invokeCallbacks: Boolean) {
        stopSpeakingPulse()
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
        if (invokeCallbacks) {
            val callbacks = pendingCallbacks.values.toList()
            pendingCallbacks.clear()
            callbacks.forEach { it.invoke() }
        } else {
            pendingCallbacks.clear()
        }
    }

    fun shutdown() {
        stopInternal(invokeCallbacks = false)
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ready = false
    }

    private fun startSpeakingPulse() {
        if (pulseJob?.isActive == true) return
        pulseJob = scope.launch {
            var phase = 0.0
            while (isActive) {
                phase += 0.45
                val level = (0.45 + 0.35 * kotlin.math.sin(phase) + 0.15 * kotlin.math.cos(phase * 2.3)).toFloat()
                JarvisEventBus.emitAudioLevel(level.coerceIn(0.15f, 0.95f))
                delay(65)
            }
        }
    }

    private fun stopSpeakingPulse() {
        pulseJob?.cancel()
        pulseJob = null
        JarvisEventBus.emitAudioLevel(0f)
    }

    private fun sanitizeForSpeech(raw: String): String {
        return raw
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("[*_`#>]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun splitIntoChunks(text: String, maxLen: Int): List<String> {
        if (text.length <= maxLen) return listOf(text)
        val result = mutableListOf<String>()
        var idx = 0
        while (idx < text.length) {
            var end = (idx + maxLen).coerceAtMost(text.length)
            if (end < text.length) {
                val breakAt = text.lastIndexOf('.', end).takeIf { it > idx + 100 }
                    ?: text.lastIndexOf(' ', end).takeIf { it > idx + 50 }
                    ?: end
                end = breakAt
            }
            result.add(text.substring(idx, end).trim())
            idx = end
        }
        return result.filter { it.isNotBlank() }
    }

    fun listAvailableVoices(): List<String> {
        val voices = tts?.voices ?: return emptyList()
        return voices
            .filter { it.locale.language in setOf("en", "hi", "bn") }
            .sortedBy { "${it.locale.toLanguageTag()}_${it.name}" }
            .map { "${it.name} (${it.locale.toLanguageTag()})" }
    }

    private fun applyMovieJarvisVoiceAndMood(
        engine: TextToSpeech,
        locale: Locale,
        mood: String,
        preferredVoiceName: String
    ) {
        val isHindi = locale.language == "hi" || locale.language == "bn"
        val (pitch, rate) = when (mood.lowercase()) {
            "sarcastic" -> if (isHindi) 0.94f to 0.96f else 0.86f to 0.94f
            "focused" -> if (isHindi) 0.96f to 1.08f else 0.92f to 1.10f
            "friendly" -> if (isHindi) 1.00f to 1.02f else 0.96f to 1.02f
            "energetic" -> if (isHindi) 1.04f to 1.06f else 1.02f to 1.07f
            "mentor" -> if (isHindi) 0.95f to 0.95f else 0.89f to 0.94f
            else -> if (isHindi) 0.96f to 0.99f else 0.88f to 0.97f // classic_jarvis British baritone cadence
        }
        engine.setPitch(pitch)
        engine.setSpeechRate(rate)

        try {
            val voices = engine.voices ?: return
            if (!isHindi && preferredVoiceName.isNotBlank()) {
                val cleanName = preferredVoiceName.substringBefore(" (").trim()
                val custom = voices.firstOrNull { it.name == cleanName }
                if (custom != null) {
                    engine.voice = custom
                    return
                }
            }
            if (locale.language == "en" && locale.country != "IN") {
                val bestBritish = pickBritishMaleJarvisVoice(voices)
                if (bestBritish != null) {
                    engine.voice = bestBritish
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun pickBritishMaleJarvisVoice(voices: Set<Voice>): Voice? {
        val ukVoices = voices.filter {
            it.locale.language == "en" && it.locale.country.equals("GB", ignoreCase = true)
        }
        if (ukVoices.isEmpty()) return null

        // Google TTS British male identifiers (gbd, rjs, fis, etc.) and common male names
        val maleCues = listOf("gbd", "rjs", "fis", "male", "daniel", "arthur", "oliver", "george", "ryan")
        return ukVoices
            .sortedWith(
                compareByDescending<Voice> { v ->
                    val n = v.name.lowercase()
                    maleCues.any { n.contains(it) }
                }.thenByDescending { v ->
                    !v.isNetworkConnectionRequired // prefer zero-latency offline voice on 4GB RAM
                }.thenByDescending { v ->
                    v.quality
                }
            )
            .firstOrNull()
    }

    private fun detectLocale(text: String, hint: String): Locale {
        if (hint.isNotBlank() && hint != "auto" && hint != "bilingual_hi_en") {
            return Locale.forLanguageTag(hint)
        }
        // Script-based automatic language identification
        for (ch in text) {
            when (ch.code) {
                in 0x0900..0x097F -> return Locale("hi", "IN") // Devanagari (Hindi)
                in 0x0980..0x09FF -> return Locale("bn", "IN") // Bengali
                in 0x0600..0x06FF -> return Locale("ar", "SA") // Arabic
                in 0x3040..0x30FF -> return Locale.JAPANESE     // Hiragana / Katakana
                in 0x4E00..0x9FFF -> return Locale.SIMPLIFIED_CHINESE // CJK
            }
        }
        val lower = text.lowercase()
        val hinglishCues = listOf("hai ", "haan ", "nahi ", "kya ", "karo ", "mera ", "aap ", "theek ", "bhai ", "chalu ", "samajh ", "batao ")
        if (hinglishCues.any { lower.contains(it) }) {
            return Locale("en", "IN")
        }
        // Default English to British UK (Iron Man JARVIS cadence), fallback handled by speak()
        return Locale.UK
    }
}
