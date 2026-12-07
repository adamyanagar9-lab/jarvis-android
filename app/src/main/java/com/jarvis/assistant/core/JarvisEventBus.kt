package com.jarvis.assistant.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class JarvisState(val label: String) {
    SLEEPING("STANDBY"),
    LISTENING("LISTENING"),
    THINKING("PROCESSING"),
    SPEAKING("SPEAKING"),
    CONFIRMING("AWAITING CONFIRMATION"),
    ERROR("ERROR")
}

sealed class JarvisUiEvent {
    data class StateChanged(val state: JarvisState, val statusText: String = "") : JarvisUiEvent()
    data class AudioLevel(val level: Float) : JarvisUiEvent()
    data class PartialTranscript(val text: String) : JarvisUiEvent()
    data class ChatMessage(
        val id: Long,
        val role: String, // "user" | "assistant" | "step" | "system"
        val text: String,
        val timestamp: Long = System.currentTimeMillis()
    ) : JarvisUiEvent()
    data class ConfirmationRequest(
        val requestId: String,
        val title: String,
        val detail: String,
        val riskLevel: String
    ) : JarvisUiEvent()
    data class ConfirmationResolved(val requestId: String, val approved: Boolean) : JarvisUiEvent()
    data class WakeModelProgress(val percent: Int, val message: String, val ready: Boolean) : JarvisUiEvent()
    data class MoodChanged(val mood: String, val note: String) : JarvisUiEvent()
    data object CustomizationChanged : JarvisUiEvent()
    data class StatusSnapshot(val jsonPayload: String) : JarvisUiEvent()
}

/**
 * Process-wide state & event bus shared between foreground services and WebView UI.
 */
object JarvisEventBus {
    private val _state = MutableStateFlow(JarvisState.SLEEPING)
    val state: StateFlow<JarvisState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<JarvisUiEvent>(replay = 0, extraBufferCapacity = 64)
    val events: SharedFlow<JarvisUiEvent> = _events.asSharedFlow()

    private val _screenSharingActive = MutableStateFlow(false)
    val screenSharingActive: StateFlow<Boolean> = _screenSharingActive.asStateFlow()

    private val _wakeModelReady = MutableStateFlow(false)
    val wakeModelReady: StateFlow<Boolean> = _wakeModelReady.asStateFlow()

    fun updateState(newState: JarvisState, statusText: String = "") {
        _state.value = newState
        _events.tryEmit(JarvisUiEvent.StateChanged(newState, statusText))
    }

    fun emitAudioLevel(level: Float) {
        _events.tryEmit(JarvisUiEvent.AudioLevel(level.coerceIn(0f, 1f)))
    }

    fun emitPartialTranscript(text: String) {
        _events.tryEmit(JarvisUiEvent.PartialTranscript(text))
    }

    fun emitChat(role: String, text: String, id: Long = System.currentTimeMillis()) {
        _events.tryEmit(JarvisUiEvent.ChatMessage(id = id, role = role, text = text))
    }

    fun emitConfirmation(requestId: String, title: String, detail: String, riskLevel: String = "medium") {
        _events.tryEmit(JarvisUiEvent.ConfirmationRequest(requestId, title, detail, riskLevel))
    }

    fun emitConfirmationResolved(requestId: String, approved: Boolean) {
        _events.tryEmit(JarvisUiEvent.ConfirmationResolved(requestId, approved))
    }

    fun emitWakeModelProgress(percent: Int, message: String, ready: Boolean) {
        _wakeModelReady.value = ready
        _events.tryEmit(JarvisUiEvent.WakeModelProgress(percent, message, ready))
    }

    fun emitMoodChanged(mood: String, note: String) {
        _events.tryEmit(JarvisUiEvent.MoodChanged(mood, note))
    }

    fun emitCustomizationChanged() {
        _events.tryEmit(JarvisUiEvent.CustomizationChanged)
    }

    fun setScreenSharingActive(active: Boolean) {
        _screenSharingActive.value = active
    }
}
