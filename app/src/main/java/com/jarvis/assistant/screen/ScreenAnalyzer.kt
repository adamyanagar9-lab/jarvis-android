package com.jarvis.assistant.screen

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jarvis.assistant.accessibility.JarvisAccessibilityService
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

data class ScreenContextSnapshot(
    val summaryText: String,
    val imageBase64Jpeg: String?,
    val hasScreenshot: Boolean,
    val hasAccessibilityTree: Boolean
)

/**
 * Combines MediaProjection screenshot + ML Kit OCR (Latin & Devanagari) + Accessibility UI Tree
 * into a unified multimodal snapshot for the AI Brain.
 */
object ScreenAnalyzer {

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val devanagariRecognizer by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    suspend fun captureAndAnalyze(): ScreenContextSnapshot {
        val accessibilityTree = JarvisAccessibilityService.instance
            ?.getUiHierarchySummary()
            ?.getOrNull()

        val manager = ScreenProjectionService.captureManager
        if (manager == null) {
            val summary = JSONObject().apply {
                put("screenshotCaptured", false)
                put("note", "MediaProjection screen capture is not enabled yet. Ask user to tap 'Enable Screen Vision' if visual inspection is needed.")
                if (accessibilityTree != null) {
                    put("accessibilityUiTree", JSONObject(accessibilityTree))
                }
            }.toString()
            return ScreenContextSnapshot(
                summaryText = summary,
                imageBase64Jpeg = null,
                hasScreenshot = false,
                hasAccessibilityTree = accessibilityTree != null
            )
        }

        val captured = manager.captureNow()
        if (captured.isFailure) {
            val err = captured.exceptionOrNull()?.message ?: "Screen capture failed"
            val summary = JSONObject().apply {
                put("screenshotCaptured", false)
                put("error", err)
                if (accessibilityTree != null) {
                    put("accessibilityUiTree", JSONObject(accessibilityTree))
                }
            }.toString()
            return ScreenContextSnapshot(
                summaryText = summary,
                imageBase64Jpeg = null,
                hasScreenshot = false,
                hasAccessibilityTree = accessibilityTree != null
            )
        }

        val screen = captured.getOrThrow()
        val ocrText = try {
            runOcr(screen.bitmap)
        } finally {
            // Recycle bitmap immediately after OCR to preserve RAM on 4 GB devices
            screen.bitmap.recycle()
        }

        val summary = JSONObject().apply {
            put("screenshotCaptured", true)
            put("resolution", "${screen.width}x${screen.height}")
            put("ocrText", ocrText)
            if (accessibilityTree != null) {
                put("accessibilityUiTree", JSONObject(accessibilityTree))
            } else {
                put("accessibilityNote", "Accessibility service not enabled; use visual inspection + OCR.")
            }
        }.toString()

        return ScreenContextSnapshot(
            summaryText = summary,
            imageBase64Jpeg = screen.base64Jpeg,
            hasScreenshot = true,
            hasAccessibilityTree = accessibilityTree != null
        )
    }

    private suspend fun runOcr(bitmap: Bitmap): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        val latin = recognizeText(latinRecognizer, image)
        // Run Devanagari OCR only if helpful or always merge concisely
        val deva = recognizeText(devanagariRecognizer, image)
        return buildString {
            if (latin.isNotBlank()) append(latin.trim())
            if (deva.isNotBlank() && deva != latin) {
                if (isNotEmpty()) append("\n--- Devanagari OCR ---\n")
                append(deva.trim())
            }
        }.take(3500)
    }

    private suspend fun recognizeText(
        client: com.google.mlkit.vision.text.TextRecognizer,
        image: InputImage
    ): String = suspendCancellableCoroutine { cont ->
        client.process(image)
            .addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result.text ?: "")
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume("")
            }
    }
}
