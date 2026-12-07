package com.jarvis.assistant.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.brain.JarvisBrain
import com.jarvis.assistant.core.JarvisConfig
import com.jarvis.assistant.core.JarvisEventBus
import com.jarvis.assistant.core.JarvisState
import com.jarvis.assistant.speech.SpeechRecognitionManager
import com.jarvis.assistant.tools.ConfirmationCoordinator
import com.jarvis.assistant.tools.ToolRegistry
import com.jarvis.assistant.tts.JarvisSoundEffects
import com.jarvis.assistant.tts.JarvisTtsManager
import com.jarvis.assistant.ui.MainActivity
import com.jarvis.assistant.wakeword.VoskModelManager
import com.jarvis.assistant.wakeword.VoskWakeWordEngine
import com.jarvis.assistant.wakeword.WakeWordEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Always-ready background ForegroundService (microphone type on Android 14).
 * Orchestrates:
 *   Vosk offline wake-word ("Hey Jarvis") <-> SpeechRecognizer <-> JarvisBrain <-> Multilingual TTS
 */
class JarvisForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var config: JarvisConfig
    private lateinit var wakeEngine: WakeWordEngine
    private lateinit var speechManager: SpeechRecognitionManager
    private lateinit var ttsManager: JarvisTtsManager
    private lateinit var brain: JarvisBrain

    private var activeTaskJob: Job? = null
    private var consecutiveTimeouts = 0
    @Volatile
    private var sleepingRequested = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        val app = application as JarvisApp
        config = app.config
        wakeEngine = VoskWakeWordEngine(this)
        speechManager = SpeechRecognitionManager(this)
        ttsManager = JarvisTtsManager(this)

        val tools = ToolRegistry(this, config, app.memoryRepository) { prompt ->
            if (config.speakResponses) {
                ttsManager.speak(
                    text = prompt,
                    languageHint = config.preferredLanguage,
                    mood = config.moodName,
                    preferredVoiceName = config.preferredVoiceName
                )
            }
        }
        brain = JarvisBrain(this, config, app.memoryRepository, tools)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START

        if (action == ACTION_STOP_SERVICE) {
            stopAllAndShutdown()
            return START_NOT_STICKY
        }

        if (!hasMicPermission()) {
            JarvisEventBus.updateState(JarvisState.ERROR, "Microphone permission required")
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification("Standby — Say 'Hey Jarvis'")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        when (action) {
            ACTION_START -> enterStandbyMode(announce = false)
            ACTION_WAKE_NOW -> triggerManualWake()
            ACTION_SLEEP_NOW -> goToSleep(announce = true)
            ACTION_INTERRUPT -> interruptAndStop()
            ACTION_TEXT_INPUT -> {
                val text = intent?.getStringExtra(EXTRA_TEXT).orEmpty()
                if (text.isNotBlank()) handleUserUtterance(text, fromVoice = false)
            }
        }
        return START_STICKY
    }

    fun enterStandbyMode(announce: Boolean = false) {
        sleepingRequested = true
        speechManager.stopListening()
        if (announce && config.speakResponses) {
            if (config.soundEffectsEnabled) JarvisSoundEffects.playSleepChime()
            JarvisEventBus.updateState(JarvisState.SPEAKING, "Going to sleep")
            ttsManager.speak(
                text = "Standing by, sir. Say Hey Jarvis whenever you need me.",
                languageHint = config.preferredLanguage,
                mood = config.moodName,
                preferredVoiceName = config.preferredVoiceName
            ) {
                startWakeWordIfEnabled()
            }
        } else {
            startWakeWordIfEnabled()
        }
    }

    private fun startWakeWordIfEnabled() {
        JarvisEventBus.updateState(
            JarvisState.SLEEPING,
            if (config.wakeWordEnabled && VoskModelManager.isModelReady(this)) {
                "Standby — Say 'Hey Jarvis'"
            } else if (config.wakeWordEnabled) {
                "Standby — Download wake model in Settings"
            } else {
                "Standby — Tap orb to talk"
            }
        )
        updateNotification(JarvisEventBus.state.value.label)

        if (config.wakeWordEnabled && VoskModelManager.isModelReady(this)) {
            wakeEngine.start(
                onWakeWordDetected = {
                    serviceScope.launch { onWakeTriggered() }
                },
                onError = { err ->
                    JarvisEventBus.emitChat("system", err)
                }
            )
        } else {
            wakeEngine.stop()
        }
    }

    private fun onWakeTriggered() {
        sleepingRequested = false
        consecutiveTimeouts = 0
        activeTaskJob?.cancel()
        ttsManager.stop()
        wakeEngine.pauseForSpeech()

        JarvisEventBus.emitChat("system", "Wake word detected: \"Hey Jarvis\"")
        if (config.soundEffectsEnabled) JarvisSoundEffects.playWakeChime()
        if (config.speakResponses) {
            JarvisEventBus.updateState(JarvisState.SPEAKING, "At your service. Yes, I'm listening.")
            ttsManager.speak(
                text = "At your service. Yes, I'm listening.",
                languageHint = config.preferredLanguage,
                mood = config.moodName,
                preferredVoiceName = config.preferredVoiceName
            ) {
                if (!sleepingRequested) beginSpeechCapture()
            }
        } else {
            beginSpeechCapture()
        }
    }

    fun triggerManualWake() {
        sleepingRequested = false
        consecutiveTimeouts = 0
        // If currently speaking, tapping orb interrupts JARVIS and immediately listens!
        if (JarvisEventBus.state.value == JarvisState.SPEAKING) {
            ttsManager.stop()
        }
        activeTaskJob?.cancel()
        wakeEngine.pauseForSpeech()
        beginSpeechCapture()
    }

    fun goToSleep(announce: Boolean = true) {
        activeTaskJob?.cancel()
        ConfirmationCoordinator.cancelAll()
        ttsManager.stop()
        enterStandbyMode(announce = announce)
    }

    fun interruptAndStop() {
        sleepingRequested = true
        activeTaskJob?.cancel()
        ConfirmationCoordinator.cancelAll()
        ttsManager.stop()
        speechManager.stopListening()
        JarvisEventBus.emitChat("system", "Operation stopped by user.")
        startWakeWordIfEnabled()
    }

    fun submitTextFromUi(text: String) {
        if (text.isBlank()) return
        // If confirmation dialog is pending and user types yes/no
        if (JarvisEventBus.state.value == JarvisState.CONFIRMING && tryResolveVoiceConfirmation(text)) {
            return
        }
        if (JarvisEventBus.state.value == JarvisState.SPEAKING) {
            ttsManager.stop()
        }
        handleUserUtterance(text.trim(), fromVoice = false)
    }

    fun refreshWakeEngineState() {
        if (JarvisEventBus.state.value == JarvisState.SLEEPING) {
            startWakeWordIfEnabled()
        }
    }

    fun getAvailableVoices(): List<String> = ttsManager.listAvailableVoices()

    fun testJarvisVoice() {
        if (config.soundEffectsEnabled) JarvisSoundEffects.playWakeChime()
        ttsManager.speak(
            text = "All systems online, sir. Voice calibration set to ${config.moodName.replace('_', ' ')} mode.",
            languageHint = "en-GB",
            mood = config.moodName,
            preferredVoiceName = config.preferredVoiceName
        )
    }

    private fun beginSpeechCapture() {
        if (!hasMicPermission()) {
            JarvisEventBus.updateState(JarvisState.ERROR, "Microphone permission denied")
            return
        }
        wakeEngine.pauseForSpeech()
        JarvisEventBus.updateState(JarvisState.LISTENING, "Listening...")
        updateNotification("Listening...")

        // Small 120ms settle delay after releasing Vosk AudioRecord on MediaTek devices
        serviceScope.launch {
            delay(120)
            speechManager.startListening(config.preferredLanguage, object : SpeechRecognitionManager.Listener {
                override fun onReady() {
                    JarvisEventBus.updateState(JarvisState.LISTENING, "Listening...")
                }

                override fun onPartial(text: String) {
                    // Already emitted via JarvisEventBus
                }

                override fun onFinalResult(text: String) {
                    consecutiveTimeouts = 0
                    JarvisEventBus.emitPartialTranscript("")
                    if (isSleepPhrase(text)) {
                        JarvisEventBus.emitChat("user", text)
                        goToSleep(announce = true)
                        return
                    }
                    handleUserUtterance(text, fromVoice = true)
                }

                override fun onTimeoutOrNoMatch() {
                    JarvisEventBus.emitPartialTranscript("")
                    if (sleepingRequested) return
                    consecutiveTimeouts++
                    if (config.continuousConversation && consecutiveTimeouts < 2) {
                        beginSpeechCapture()
                    } else {
                        enterStandbyMode(announce = false)
                    }
                }

                override fun onError(code: Int, message: String) {
                    JarvisEventBus.emitPartialTranscript("")
                    JarvisEventBus.emitChat("system", message)
                    enterStandbyMode(announce = false)
                }
            })
        }
    }

    private fun handleUserUtterance(text: String, fromVoice: Boolean) {
        sleepingRequested = false
        wakeEngine.pauseForSpeech()
        speechManager.stopListening()
        JarvisEventBus.emitChat("user", text)

        activeTaskJob?.cancel()
        activeTaskJob = serviceScope.launch {
            JarvisEventBus.updateState(JarvisState.THINKING, "Thinking...")
            updateNotification("Processing request...")

            val reply = try {
                brain.processUserInput(text)
            } catch (ce: CancellationException) {
                return@launch
            } catch (e: Exception) {
                "Something went wrong while processing that: ${e.message ?: "unknown error"}"
            }

            JarvisEventBus.emitChat("assistant", reply)

            if (config.speakResponses) {
                JarvisEventBus.updateState(JarvisState.SPEAKING, "Speaking...")
                updateNotification("Speaking...")
                ttsManager.speak(
                    text = reply,
                    languageHint = config.preferredLanguage,
                    mood = config.moodName,
                    preferredVoiceName = config.preferredVoiceName
                ) {
                    if (!sleepingRequested) {
                        if (fromVoice && config.continuousConversation) {
                            beginSpeechCapture()
                        } else {
                            startWakeWordIfEnabled()
                        }
                    }
                }
            } else {
                if (fromVoice && config.continuousConversation) {
                    beginSpeechCapture()
                } else {
                    startWakeWordIfEnabled()
                }
            }
        }
    }

    private fun tryResolveVoiceConfirmation(text: String): Boolean {
        val lower = text.lowercase().trim()
        val yesWords = setOf("yes", "yeah", "yep", "confirm", "approve", "ok", "okay", "haan", "ha", "kar do", "theek hai")
        val noWords = setOf("no", "nope", "cancel", "deny", "stop", "nahi", "mat karo", "ruko")
        return when {
            yesWords.any { lower == it || lower.startsWith("$it ") } -> ConfirmationCoordinator.resolveLatest(true)
            noWords.any { lower == it || lower.startsWith("$it ") } -> ConfirmationCoordinator.resolveLatest(false)
            else -> false
        }
    }

    private fun isSleepPhrase(text: String): Boolean {
        val l = text.lowercase().trim()
        return l == "go to sleep" ||
            l == "jarvis go to sleep" ||
            l == "hey jarvis go to sleep" ||
            l == "stop listening" ||
            l == "sleep mode" ||
            l == "so jao" ||
            l == "jarvis sleep"
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun updateNotification(status: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
        nm?.notify(NOTIF_ID, buildNotification(status))
    }

    private fun buildNotification(status: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val wakeIntent = PendingIntent.getService(
            this, 2,
            Intent(this, JarvisForegroundService::class.java).apply { action = ACTION_WAKE_NOW },
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 3,
            Intent(this, JarvisForegroundService::class.java).apply { action = ACTION_STOP_SERVICE },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, JarvisApp.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_jarvis_notif)
            .setContentTitle("JARVIS Active")
            .setContentText(status)
            .setContentIntent(openIntent)
            .addAction(0, "Listen", wakeIntent)
            .addAction(0, "Shutdown", stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun stopAllAndShutdown() {
        activeTaskJob?.cancel()
        ConfirmationCoordinator.cancelAll()
        wakeEngine.stop()
        speechManager.stopListening()
        ttsManager.shutdown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        activeTaskJob?.cancel()
        wakeEngine.stop()
        speechManager.stopListening()
        ttsManager.shutdown()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIF_ID = 1001
        const val ACTION_START = "com.jarvis.assistant.START"
        const val ACTION_WAKE_NOW = "com.jarvis.assistant.WAKE_NOW"
        const val ACTION_SLEEP_NOW = "com.jarvis.assistant.SLEEP_NOW"
        const val ACTION_INTERRUPT = "com.jarvis.assistant.INTERRUPT"
        const val ACTION_TEXT_INPUT = "com.jarvis.assistant.TEXT_INPUT"
        const val ACTION_STOP_SERVICE = "com.jarvis.assistant.STOP_SERVICE"
        const val EXTRA_TEXT = "extra_text"

        @Volatile
        var instance: JarvisForegroundService? = null
            private set

        fun sendAction(context: Context, action: String, extraText: String? = null) {
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                this.action = action
                if (extraText != null) putExtra(EXTRA_TEXT, extraText)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
