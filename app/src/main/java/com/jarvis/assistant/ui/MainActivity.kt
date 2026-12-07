package com.jarvis.assistant.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.jarvis.assistant.core.JarvisEventBus
import com.jarvis.assistant.core.JarvisUiEvent
import com.jarvis.assistant.screen.ScreenProjectionService
import com.jarvis.assistant.service.JarvisForegroundService
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var bridge: JarvisWebBridge

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (hasMicPermission()) {
            JarvisForegroundService.sendAction(this, JarvisForegroundService.ACTION_START)
        }
        bridge.requestSnapshot()
    }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            ScreenProjectionService.startWithConsent(this, result.resultCode, result.data!!)
            JarvisEventBus.emitChat("system", "Screen Vision enabled.")
        } else {
            JarvisEventBus.emitChat("system", "Screen Vision permission declined.")
        }
        bridge.requestSnapshot()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this).apply {
            setBackgroundColor(0xFF030712.toInt())
        }
        setContentView(webView)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            useWideViewPort = true
            loadWithOverviewMode = true
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

            override fun onPageFinished(view: WebView?, url: String?) {
                bridge.requestSnapshot()
            }
        }

        bridge = JarvisWebBridge(this, lifecycleScope) { eventName, payloadJson ->
            dispatchToWeb(eventName, payloadJson)
        }
        webView.addJavascriptInterface(bridge, "JarvisNative")
        webView.loadUrl("https://appassets.androidplatform.net/assets/ui/index.html")

        observeBusEvents()
        ensureServiceOrAskPermissions()
    }

    override fun onResume() {
        super.onResume()
        if (::bridge.isInitialized) {
            bridge.requestSnapshot()
        }
    }

    private fun observeBusEvents() {
        lifecycleScope.launch {
            JarvisEventBus.events.collect { ev ->
                when (ev) {
                    is JarvisUiEvent.StateChanged -> {
                        dispatchToWeb("state", JSONObject().apply {
                            put("state", ev.state.name)
                            put("label", ev.state.label)
                            put("statusText", ev.statusText)
                        }.toString())
                    }
                    is JarvisUiEvent.AudioLevel -> {
                        dispatchToWeb("audio", JSONObject().put("level", ev.level.toDouble()).toString())
                    }
                    is JarvisUiEvent.PartialTranscript -> {
                        dispatchToWeb("partial", JSONObject().put("text", ev.text).toString())
                    }
                    is JarvisUiEvent.ChatMessage -> {
                        dispatchToWeb("chat", JSONObject().apply {
                            put("id", ev.id)
                            put("role", ev.role)
                            put("text", ev.text)
                            put("timestamp", ev.timestamp)
                        }.toString())
                    }
                    is JarvisUiEvent.ConfirmationRequest -> {
                        dispatchToWeb("confirm_request", JSONObject().apply {
                            put("requestId", ev.requestId)
                            put("title", ev.title)
                            put("detail", ev.detail)
                            put("riskLevel", ev.riskLevel)
                        }.toString())
                    }
                    is JarvisUiEvent.ConfirmationResolved -> {
                        dispatchToWeb("confirm_resolved", JSONObject().apply {
                            put("requestId", ev.requestId)
                            put("approved", ev.approved)
                        }.toString())
                    }
                    is JarvisUiEvent.WakeModelProgress -> {
                        dispatchToWeb("wake_progress", JSONObject().apply {
                            put("percent", ev.percent)
                            put("message", ev.message)
                            put("ready", ev.ready)
                        }.toString())
                    }
                    is JarvisUiEvent.MoodChanged -> {
                        dispatchToWeb("mood", JSONObject().apply {
                            put("mood", ev.mood)
                            put("note", ev.note)
                        }.toString())
                    }
                    is JarvisUiEvent.CustomizationChanged -> bridge.requestSnapshot()
                    is JarvisUiEvent.StatusSnapshot -> {
                        dispatchToWeb("snapshot", ev.jsonPayload)
                    }
                }
            }
        }
    }

    private fun dispatchToWeb(eventName: String, payloadJson: String) {
        runOnUiThread {
            val safeEvent = JSONObject.quote(eventName)
            webView.evaluateJavascript(
                "window.JarvisUI && window.JarvisUI.onNativeEvent($safeEvent, $payloadJson);",
                null
            )
        }
    }

    private fun ensureServiceOrAskPermissions() {
        if (hasMicPermission()) {
            JarvisForegroundService.sendAction(this, JarvisForegroundService.ACTION_START)
        } else {
            requestAllCorePermissions()
        }
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun hasNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true

    fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    fun requestAllCorePermissions() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
            needed.add(Manifest.permission.READ_MEDIA_IMAGES)
            needed.add(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(needed.toTypedArray())
    }

    fun toggleScreenProjection() {
        if (JarvisEventBus.screenSharingActive.value) {
            ScreenProjectionService.stop(this)
            JarvisEventBus.emitChat("system", "Screen Vision stopped.")
            bridge.requestSnapshot()
        } else {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
        }
    }

    fun openAccessibilitySettingsScreen() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    @SuppressLint("BatteryLife")
    fun requestBatteryOptimizationExemption() {
        if (!isIgnoringBatteryOptimizations()) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
