package com.jarvis.assistant.screen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.min

data class CapturedScreen(
    val bitmap: Bitmap,
    val base64Jpeg: String,
    val width: Int,
    val height: Int
)

/**
 * On-demand MediaProjection frame capturer tuned for 4 GB RAM devices:
 * captures single frames only when requested and recycles intermediate bitmaps immediately.
 */
class ScreenCaptureManager(
    context: Context,
    private val mediaProjection: MediaProjection
) {
    private val metrics = context.resources.displayMetrics
    private val captureWidth: Int
    private val captureHeight: Int
    private val densityDpi: Int = metrics.densityDpi

    private val handlerThread = HandlerThread("JarvisScreenCap").apply { start() }
    private val handler = Handler(handlerThread.looper)

    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null

    init {
        val rawW = metrics.widthPixels.coerceAtLeast(360)
        val rawH = metrics.heightPixels.coerceAtLeast(640)
        val scale = min(1f, 720f / rawW.toFloat())
        captureWidth = (rawW * scale).toInt().coerceAtLeast(360)
        captureHeight = (rawH * scale).toInt().coerceAtLeast(640)

        imageReader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "JarvisScreenCapture",
            captureWidth,
            captureHeight,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface,
            null,
            handler
        )
    }

    suspend fun captureNow(): Result<CapturedScreen> = withContext(Dispatchers.Default) {
        val reader = imageReader ?: return@withContext Result.failure(IllegalStateException("Screen reader closed"))

        // Allow VirtualDisplay a short frame refresh
        var image = reader.acquireLatestImage()
        if (image == null) {
            delay(180)
            image = reader.acquireLatestImage()
        }
        if (image == null) {
            return@withContext Result.failure(IllegalStateException("No screen frame available yet; try again."))
        }

        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * captureWidth

            val paddedBitmap = Bitmap.createBitmap(
                captureWidth + rowPadding / pixelStride,
                captureHeight,
                Bitmap.Config.ARGB_8888
            )
            paddedBitmap.copyPixelsFromBuffer(buffer)

            val cropped = Bitmap.createBitmap(paddedBitmap, 0, 0, captureWidth, captureHeight)
            if (paddedBitmap !== cropped) paddedBitmap.recycle()

            val baos = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.JPEG, 75, baos)
            val base64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

            Result.success(CapturedScreen(cropped, base64, captureWidth, captureHeight))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            image.close()
        }
    }

    fun release() {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        try {
            mediaProjection.stop()
        } catch (_: Exception) {
        }
        handlerThread.quitSafely()
        virtualDisplay = null
        imageReader = null
    }
}
