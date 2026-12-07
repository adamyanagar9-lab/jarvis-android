package com.jarvis.assistant.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AiProviderType(val id: String, val defaultModel: String) {
    GEMINI("gemini", "gemini-2.5-flash"),
    CLAUDE("claude", "claude-sonnet-4-20250514"),
    OPENAI_COMPAT("openai_compat", "llama-3.3-70b-versatile");

    companion object {
        fun fromId(id: String?): AiProviderType =
            entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

/**
 * Stores API keys inside Android Keystore-backed EncryptedSharedPreferences.
 * Keys are never passed back to WebView JavaScript or logged.
 */
class JarvisConfig(context: Context) {

    private val prefs: SharedPreferences = createSecurePrefs(context)

    private fun createSecurePrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "jarvis_secure_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            // Fallback only if Keystore is corrupted after backup restore
            context.getSharedPreferences("jarvis_prefs_fallback", Context.MODE_PRIVATE)
        }
    }

    var providerType: AiProviderType
        get() = AiProviderType.fromId(prefs.getString(KEY_PROVIDER, AiProviderType.GEMINI.id))
        set(value) = prefs.edit().putString(KEY_PROVIDER, value.id).apply()

    var modelName: String
        get() = prefs.getString(KEY_MODEL, providerType.defaultModel)
            ?.takeIf { it.isNotBlank() } ?: providerType.defaultModel
        set(value) = prefs.edit().putString(KEY_MODEL, value.trim()).apply()

    var openAiBaseUrl: String
        get() = prefs.getString(KEY_OPENAI_BASE_URL, "https://api.groq.com/openai/v1")
            ?.takeIf { it.isNotBlank() } ?: "https://api.groq.com/openai/v1"
        set(value) = prefs.edit().putString(KEY_OPENAI_BASE_URL, value.trim().trimEnd('/')).apply()

    var preferredLanguage: String
        get() = prefs.getString(KEY_LANGUAGE, "bilingual_hi_en") ?: "bilingual_hi_en"
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value).apply()

    var moodName: String
        get() = prefs.getString(KEY_MOOD_NAME, "classic_jarvis") ?: "classic_jarvis"
        set(value) = prefs.edit().putString(KEY_MOOD_NAME, value.trim().lowercase()).apply()

    var moodCustomNote: String
        get() = prefs.getString(KEY_MOOD_NOTE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_MOOD_NOTE, value.trim()).apply()

    var preferredVoiceName: String
        get() = prefs.getString(KEY_PREFERRED_VOICE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PREFERRED_VOICE, value.trim()).apply()

    var soundEffectsEnabled: Boolean
        get() = prefs.getBoolean(KEY_SFX_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_SFX_ENABLED, value).apply()

    var continuousConversation: Boolean
        get() = prefs.getBoolean(KEY_CONTINUOUS, true)
        set(value) = prefs.edit().putBoolean(KEY_CONTINUOUS, value).apply()

    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKE_WORD_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_WAKE_WORD_ENABLED, value).apply()

    var speakResponses: Boolean
        get() = prefs.getBoolean(KEY_SPEAK_RESPONSES, true)
        set(value) = prefs.edit().putBoolean(KEY_SPEAK_RESPONSES, value).apply()

    /** Safe visual presets only: the AI can select a theme, but cannot inject CSS or scripts. */
    var uiTheme: String
        get() = prefs.getString(KEY_UI_THEME, "cyan") ?: "cyan"
        set(value) {
            val safe = value.trim().lowercase().takeIf { it in UI_THEMES } ?: "cyan"
            prefs.edit().putString(KEY_UI_THEME, safe).apply()
        }

    var uiDensity: String
        get() = prefs.getString(KEY_UI_DENSITY, "comfortable") ?: "comfortable"
        set(value) {
            val safe = value.trim().lowercase().takeIf { it in UI_DENSITIES } ?: "comfortable"
            prefs.edit().putString(KEY_UI_DENSITY, safe).apply()
        }

    /** User-created feature buttons are prompt shortcuts, not executable code. */
    fun getCustomFeatures(): JSONArray = try {
        JSONArray(prefs.getString(KEY_CUSTOM_FEATURES, "[]") ?: "[]")
    } catch (_: Exception) {
        JSONArray()
    }

    @Synchronized
    fun addCustomFeature(name: String, description: String, prompt: String): JSONObject {
        val cleanName = name.trim().take(32)
        val cleanDescription = description.trim().take(100)
        val cleanPrompt = prompt.trim().take(1000)
        require(cleanName.isNotBlank()) { "Feature name cannot be empty." }
        require(cleanPrompt.isNotBlank()) { "Feature instruction cannot be empty." }

        val features = getCustomFeatures()
        require(features.length() < MAX_CUSTOM_FEATURES) { "You can save up to $MAX_CUSTOM_FEATURES custom features." }
        for (i in 0 until features.length()) {
            if (features.optJSONObject(i)?.optString("name")?.equals(cleanName, ignoreCase = true) == true) {
                throw IllegalArgumentException("A feature named '$cleanName' already exists.")
            }
        }

        val feature = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("name", cleanName)
            .put("description", cleanDescription)
            .put("prompt", cleanPrompt)
        features.put(feature)
        prefs.edit().putString(KEY_CUSTOM_FEATURES, features.toString()).apply()
        return feature
    }

    @Synchronized
    fun removeCustomFeature(identifier: String): Boolean {
        val target = identifier.trim()
        val current = getCustomFeatures()
        val updated = JSONArray()
        var removed = false
        for (i in 0 until current.length()) {
            val item = current.optJSONObject(i) ?: continue
            val matches = item.optString("id") == target || item.optString("name").equals(target, ignoreCase = true)
            if (matches && !removed) removed = true else updated.put(item)
        }
        if (removed) prefs.edit().putString(KEY_CUSTOM_FEATURES, updated.toString()).apply()
        return removed
    }

    fun getCustomFeaturePrompt(id: String): String? {
        val features = getCustomFeatures()
        for (i in 0 until features.length()) {
            val item = features.optJSONObject(i) ?: continue
            if (item.optString("id") == id) return item.optString("prompt").takeIf { it.isNotBlank() }
        }
        return null
    }

    fun setApiKey(provider: AiProviderType, key: String) {
        prefs.edit().putString(apiKeyPref(provider), key.trim()).apply()
    }

    fun getApiKey(provider: AiProviderType = providerType): String {
        return prefs.getString(apiKeyPref(provider), "") ?: ""
    }

    fun hasApiKey(provider: AiProviderType = providerType): Boolean =
        getApiKey(provider).isNotBlank()

    private fun apiKeyPref(provider: AiProviderType) = "api_key_${provider.id}"

    companion object {
        private const val KEY_PROVIDER = "provider"
        private const val KEY_MODEL = "model_name"
        private const val KEY_OPENAI_BASE_URL = "openai_base_url"
        private const val KEY_LANGUAGE = "preferred_language"
        private const val KEY_MOOD_NAME = "jarvis_mood_name"
        private const val KEY_MOOD_NOTE = "jarvis_mood_note"
        private const val KEY_PREFERRED_VOICE = "preferred_voice_name"
        private const val KEY_SFX_ENABLED = "sfx_enabled"
        private const val KEY_CONTINUOUS = "continuous_conversation"
        private const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
        private const val KEY_SPEAK_RESPONSES = "speak_responses"
        private const val KEY_UI_THEME = "ui_theme"
        private const val KEY_UI_DENSITY = "ui_density"
        private const val KEY_CUSTOM_FEATURES = "custom_features"
        private const val MAX_CUSTOM_FEATURES = 8
        private val UI_THEMES = setOf("cyan", "emerald", "violet", "amber", "ice")
        private val UI_DENSITIES = setOf("compact", "comfortable", "spacious")
    }
}
