package com.jarvis.assistant.ui

import android.webkit.JavascriptInterface
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.accessibility.JarvisAccessibilityService
import com.jarvis.assistant.core.AiProviderType
import com.jarvis.assistant.core.JarvisEventBus
import com.jarvis.assistant.service.JarvisForegroundService
import com.jarvis.assistant.tools.ConfirmationCoordinator
import com.jarvis.assistant.wakeword.VoskModelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Safe @JavascriptInterface bridge between the holographic WebView HUD and native Kotlin services.
 * Never exposes stored API keys back to JavaScript.
 */
class JarvisWebBridge(
    private val activity: MainActivity,
    private val scope: CoroutineScope,
    private val emitToJs: (eventName: String, payloadJson: String) -> Unit
) {

    private val app = activity.application as JarvisApp
    private val config = app.config
    private val memoryRepo = app.memoryRepository

    @JavascriptInterface
    fun requestSnapshot() {
        scope.launch(Dispatchers.IO) {
            val payload = buildSnapshotJson()
            emitToJs("snapshot", payload.toString())
        }
    }

    @JavascriptInterface
    fun wakeOrInterrupt() {
        activity.runOnUiThread {
            if (!activity.hasMicPermission()) {
                activity.requestAllCorePermissions()
                return@runOnUiThread
            }
            JarvisForegroundService.sendAction(activity, JarvisForegroundService.ACTION_WAKE_NOW)
        }
    }

    @JavascriptInterface
    fun goToSleep() {
        activity.runOnUiThread {
            JarvisForegroundService.sendAction(activity, JarvisForegroundService.ACTION_SLEEP_NOW)
        }
    }

    @JavascriptInterface
    fun stopOperation() {
        activity.runOnUiThread {
            JarvisForegroundService.instance?.interruptAndStop()
                ?: JarvisForegroundService.sendAction(activity, JarvisForegroundService.ACTION_INTERRUPT)
        }
    }

    @JavascriptInterface
    fun runCustomFeature(featureId: String) {
        val prompt = config.getCustomFeaturePrompt(featureId)
        if (prompt.isNullOrBlank()) {
            emitToJs("toast", JSONObject().put("message", "That custom feature no longer exists.").toString())
            requestSnapshot()
            return
        }
        sendText(prompt)
    }

    @JavascriptInterface
    fun sendText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        activity.runOnUiThread {
            val svc = JarvisForegroundService.instance
            if (svc != null) {
                svc.submitTextFromUi(trimmed)
            } else if (activity.hasMicPermission()) {
                JarvisForegroundService.sendAction(activity, JarvisForegroundService.ACTION_TEXT_INPUT, trimmed)
            } else {
                JarvisEventBus.emitChat("system", "Grant microphone permission first to start JARVIS background service.")
                activity.requestAllCorePermissions()
            }
        }
    }

    @JavascriptInterface
    fun resolveConfirmation(requestId: String, approved: Boolean) {
        ConfirmationCoordinator.resolve(requestId, approved)
    }

    @JavascriptInterface
    fun saveSettings(jsonStr: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val obj = JSONObject(jsonStr)
                val provider = AiProviderType.fromId(obj.optString("provider", config.providerType.id))
                config.providerType = provider
                val model = obj.optString("model", "").trim()
                if (model.isNotEmpty()) config.modelName = model else config.modelName = provider.defaultModel

                val baseUrl = obj.optString("openAiBaseUrl", "").trim()
                if (baseUrl.isNotEmpty()) config.openAiBaseUrl = baseUrl

                val newKey = obj.optString("apiKey", "").trim()
                if (newKey.isNotEmpty()) {
                    config.setApiKey(provider, newKey)
                }

                config.preferredLanguage = obj.optString("preferredLanguage", "bilingual_hi_en")
                config.moodName = obj.optString("moodName", "classic_jarvis")
                config.moodCustomNote = obj.optString("moodCustomNote", "")
                config.preferredVoiceName = obj.optString("preferredVoiceName", "")
                config.soundEffectsEnabled = obj.optBoolean("soundEffectsEnabled", true)
                config.continuousConversation = obj.optBoolean("continuousConversation", true)
                config.wakeWordEnabled = obj.optBoolean("wakeWordEnabled", true)
                config.speakResponses = obj.optBoolean("speakResponses", true)

                JarvisEventBus.emitMoodChanged(config.moodName, config.moodCustomNote)
                JarvisForegroundService.instance?.refreshWakeEngineState()
                emitToJs("toast", JSONObject().put("message", "Settings saved securely").toString())
                requestSnapshot()
            } catch (e: Exception) {
                emitToJs("toast", JSONObject().put("message", "Failed to save settings: ${e.message}").toString())
            }
        }
    }

    @JavascriptInterface
    fun testJarvisVoice() {
        activity.runOnUiThread {
            JarvisForegroundService.instance?.testJarvisVoice()
                ?: emitToJs("toast", JSONObject().put("message", "Grant mic permission first to start voice engine").toString())
        }
    }

    @JavascriptInterface
    fun downloadWakeModel() {
        scope.launch(Dispatchers.IO) {
            val res = VoskModelManager.ensureModelDownloaded(activity.applicationContext)
            if (res.isSuccess) {
                JarvisForegroundService.instance?.refreshWakeEngineState()
            }
            requestSnapshot()
        }
    }

    @JavascriptInterface
    fun requestPermissions() {
        activity.runOnUiThread { activity.requestAllCorePermissions() }
    }

    @JavascriptInterface
    fun toggleScreenVision() {
        activity.runOnUiThread { activity.toggleScreenProjection() }
    }

    @JavascriptInterface
    fun openAccessibilitySettings() {
        activity.runOnUiThread { activity.openAccessibilitySettingsScreen() }
    }

    @JavascriptInterface
    fun requestBatteryExemption() {
        activity.runOnUiThread { activity.requestBatteryOptimizationExemption() }
    }

    @JavascriptInterface
    fun addMemory(category: String, title: String, content: String) {
        scope.launch(Dispatchers.IO) {
            if (title.isNotBlank() && content.isNotBlank()) {
                memoryRepo.saveMemory(category, title, content)
                requestSnapshot()
            }
        }
    }

    @JavascriptInterface
    fun updateMemory(id: Long, category: String, title: String, content: String) {
        scope.launch(Dispatchers.IO) {
            memoryRepo.updateMemory(id, category, title, content)
            requestSnapshot()
        }
    }

    @JavascriptInterface
    fun deleteMemory(id: Long) {
        scope.launch(Dispatchers.IO) {
            memoryRepo.deleteMemory(id)
            requestSnapshot()
        }
    }

    @JavascriptInterface
    fun toggleTask(id: Long, completed: Boolean) {
        scope.launch(Dispatchers.IO) {
            memoryRepo.setTaskCompleted(id, completed)
            requestSnapshot()
        }
    }

    @JavascriptInterface
    fun deleteTask(id: Long) {
        scope.launch(Dispatchers.IO) {
            memoryRepo.deleteTask(id)
            requestSnapshot()
        }
    }

    @JavascriptInterface
    fun clearConversation() {
        scope.launch(Dispatchers.IO) {
            memoryRepo.clearConversation()
            requestSnapshot()
        }
    }

    private suspend fun buildSnapshotJson(): JSONObject {
        val recent = memoryRepo.getRecentConversation(30)
        val historyArr = JSONArray()
        for (msg in recent) {
            historyArr.put(JSONObject().apply {
                put("id", msg.id)
                put("role", msg.role)
                put("text", msg.content)
                put("timestamp", msg.timestamp)
            })
        }

        val wakeReady = VoskModelManager.isModelReady(activity)
        return JSONObject().apply {
            put("state", JarvisEventBus.state.value.name)
            put("stateLabel", JarvisEventBus.state.value.label)
            put("permissions", JSONObject().apply {
                put("microphone", activity.hasMicPermission())
                put("notifications", activity.hasNotificationPermission())
                put("accessibility", JarvisAccessibilityService.isEnabled())
                put("screenVision", JarvisEventBus.screenSharingActive.value)
                put("batteryUnrestricted", activity.isIgnoringBatteryOptimizations())
            })
            put("settings", JSONObject().apply {
                put("provider", config.providerType.id)
                put("model", config.modelName)
                put("openAiBaseUrl", config.openAiBaseUrl)
                put("hasApiKey", config.hasApiKey())
                put("preferredLanguage", config.preferredLanguage)
                put("moodName", config.moodName)
                put("moodCustomNote", config.moodCustomNote)
                put("preferredVoiceName", config.preferredVoiceName)
                put("soundEffectsEnabled", config.soundEffectsEnabled)
                put("availableVoices", JSONArray(JarvisForegroundService.instance?.getAvailableVoices().orEmpty()))
                put("continuousConversation", config.continuousConversation)
                put("wakeWordEnabled", config.wakeWordEnabled)
                put("speakResponses", config.speakResponses)
                put("uiTheme", config.uiTheme)
                put("uiDensity", config.uiDensity)
                put("customFeatures", config.getCustomFeatures())
            })
            put("wakeModelReady", wakeReady)
            put("history", historyArr)
            put("memories", JSONArray(memoryRepo.exportMemoriesJson()))
            put("tasks", JSONArray(memoryRepo.exportTasksJson()))
        }
    }
}
