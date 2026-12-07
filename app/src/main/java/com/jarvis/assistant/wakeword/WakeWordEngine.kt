package com.jarvis.assistant.wakeword

/**
 * Abstraction for always-ready background wake-word detection.
 */
interface WakeWordEngine {
    val isRunning: Boolean
    fun start(onWakeWordDetected: () -> Unit, onError: (String) -> Unit)
    fun pauseForSpeech()
    fun resumeAfterSpeech()
    fun stop()
}
