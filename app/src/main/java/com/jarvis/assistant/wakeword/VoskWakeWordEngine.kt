package com.jarvis.assistant.wakeword

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Offline "Hey Jarvis" wake-word engine powered by Vosk with constrained grammar.
 * Releases AudioRecord cleanly when paused so Android SpeechRecognizer can acquire
 * the microphone without contention on single-stream MediaTek/Android devices.
 */
class VoskWakeWordEngine(private val context: Context) : WakeWordEngine {

    private var model: Model? = null
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var audioRecord: AudioRecord? = null

    private var wakeCallback: (() -> Unit)? = null
    private var errorCallback: ((String) -> Unit)? = null
    private var lastTriggerMs = 0L

    override val isRunning: Boolean
        get() = running.get() && !paused.get()

    override fun start(onWakeWordDetected: () -> Unit, onError: (String) -> Unit) {
        wakeCallback = onWakeWordDetected
        errorCallback = onError
        if (running.get()) {
            paused.set(false)
            ensureWorkerLoop()
            return
        }

        if (!VoskModelManager.isModelReady(context)) {
            onError("Wake-word model not downloaded yet. Open Settings to download (~40 MB).")
            return
        }

        running.set(true)
        paused.set(false)
        ensureWorkerLoop()
    }

    override fun pauseForSpeech() {
        paused.set(true)
        releaseAudioRecord()
    }

    override fun resumeAfterSpeech() {
        if (!running.get()) return
        paused.set(false)
        ensureWorkerLoop()
    }

    override fun stop() {
        running.set(false)
        paused.set(false)
        releaseAudioRecord()
        workerThread?.interrupt()
        workerThread = null
        try {
            model?.close()
        } catch (_: Exception) {
        }
        model = null
    }

    @Synchronized
    private fun ensureWorkerLoop() {
        if (workerThread?.isAlive == true) return
        workerThread = thread(start = true, name = "JarvisWakeWord") {
            runRecognitionLoop()
        }
    }

    @SuppressLint("MissingPermission")
    private fun runRecognitionLoop() {
        try {
            if (model == null) {
                val modelPath = VoskModelManager.getModelDir(context).absolutePath
                model = Model(modelPath)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load Vosk model", e)
            running.set(false)
            errorCallback?.invoke("Failed to load wake model: ${e.message}")
            return
        }

        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        var recognizer: Recognizer? = null
        val pcmBuffer = ShortArray(2048)
        val byteBuffer = ByteArray(pcmBuffer.size * 2)

        try {
            while (running.get()) {
                if (paused.get()) {
                    releaseAudioRecord()
                    recognizer?.close()
                    recognizer = null
                    try {
                        Thread.sleep(150)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                if (audioRecord == null) {
                    val rec = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                    if (rec.state != AudioRecord.STATE_INITIALIZED) {
                        rec.release()
                        errorCallback?.invoke("Microphone unavailable for wake-word")
                        Thread.sleep(1000)
                        continue
                    }
                    rec.startRecording()
                    audioRecord = rec
                }

                if (recognizer == null) {
                    // Constrained grammar minimizes CPU and eliminates random false wakes
                    recognizer = Recognizer(model, sampleRate.toFloat(), "[\"hey jarvis\", \"[unk]\"]")
                }

                val rec = audioRecord ?: continue
                val readSamples = rec.read(pcmBuffer, 0, pcmBuffer.size)
                if (readSamples <= 0) continue

                // Quick RMS energy gate so complete silence doesn't waste recognizer cycles
                var sumSq = 0.0
                for (i in 0 until readSamples) {
                    val s = pcmBuffer[i].toDouble()
                    sumSq += s * s
                    byteBuffer[i * 2] = (pcmBuffer[i].toInt() and 0xFF).toByte()
                    byteBuffer[i * 2 + 1] = ((pcmBuffer[i].toInt() shr 8) and 0xFF).toByte()
                }
                val rms = kotlin.math.sqrt(sumSq / readSamples)
                if (rms < 120.0) {
                    // Feed silence briefly to flush utterance boundaries, skip heavy decoding if silent
                    continue
                }

                val byteCount = readSamples * 2
                val isFinal = recognizer.acceptWaveForm(byteBuffer, byteCount)
                val jsonStr = if (isFinal) recognizer.result else recognizer.partialResult
                val textKey = if (isFinal) "text" else "partial"
                val heard = try {
                    JSONObject(jsonStr).optString(textKey, "").lowercase().trim()
                } catch (_: Exception) {
                    ""
                }

                if (heard.contains("hey jarvis")) {
                    val now = System.currentTimeMillis()
                    if (now - lastTriggerMs > 2200L) {
                        lastTriggerMs = now
                        recognizer.reset()
                        paused.set(true)
                        releaseAudioRecord()
                        wakeCallback?.invoke()
                    }
                }
            }
        } catch (_: InterruptedException) {
            // Normal shutdown
        } catch (e: Exception) {
            Log.e(TAG, "Wake-word loop error", e)
            errorCallback?.invoke("Wake-word error: ${e.message}")
        } finally {
            releaseAudioRecord()
            try {
                recognizer?.close()
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    private fun releaseAudioRecord() {
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
    }

    companion object {
        private const val TAG = "VoskWakeWordEngine"
    }
}
