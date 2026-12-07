package com.jarvis.assistant.wakeword

import android.content.Context
import com.jarvis.assistant.core.JarvisEventBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Downloads and caches the free Apache-2.0 Vosk small English model (~40 MB)
 * for offline "Hey Jarvis" wake-word spotting.
 */
object VoskModelManager {

    private const val MODEL_DIR_NAME = "vosk-model-small-en-us-0.15"
    private const val MODEL_URL =
        "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun getModelDir(context: Context): File =
        File(File(context.filesDir, "models"), MODEL_DIR_NAME)

    fun isModelReady(context: Context): Boolean {
        val dir = getModelDir(context)
        val ready = File(dir, "am/final.mdl").exists() && File(dir, "conf/mfcc.conf").exists()
        JarvisEventBus.emitWakeModelProgress(if (ready) 100 else 0, if (ready) "Wake model ready" else "Wake model not downloaded", ready)
        return ready
    }

    suspend fun ensureModelDownloaded(context: Context): Result<File> = withContext(Dispatchers.IO) {
        if (isModelReady(context)) {
            return@withContext Result.success(getModelDir(context))
        }

        val modelsRoot = File(context.filesDir, "models").apply { mkdirs() }
        val tempZip = File(modelsRoot, "$MODEL_DIR_NAME.zip.part")
        val targetDir = getModelDir(context)

        try {
            JarvisEventBus.emitWakeModelProgress(1, "Connecting to Vosk model mirror...", false)
            val request = Request.Builder().url(MODEL_URL).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val msg = "Download failed (HTTP ${response.code})"
                    JarvisEventBus.emitWakeModelProgress(0, msg, false)
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val body = response.body ?: return@withContext Result.failure(IllegalStateException("Empty body"))
                val totalBytes = body.contentLength().coerceAtLeast(1L)
                var downloaded = 0L
                var lastPct = -1

                body.byteStream().use { input ->
                    FileOutputStream(tempZip).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val pct = ((downloaded * 80) / totalBytes).toInt().coerceIn(1, 80)
                            if (pct != lastPct) {
                                lastPct = pct
                                val mb = downloaded / (1024 * 1024)
                                JarvisEventBus.emitWakeModelProgress(pct, "Downloading wake model (${mb} MB)...", false)
                            }
                        }
                    }
                }
            }

            if (targetDir.exists()) targetDir.deleteRecursively()
            JarvisEventBus.emitWakeModelProgress(85, "Extracting offline wake model...", false)

            ZipInputStream(BufferedInputStream(tempZip.inputStream())).use { zis ->
                val canonicalRoot = modelsRoot.canonicalPath + File.separator
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val outFile = File(modelsRoot, entry.name)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                        throw SecurityException("Blocked zip path traversal: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val count = zis.read(buf)
                                if (count == -1) break
                                fos.write(buf, 0, count)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            tempZip.delete()
            if (!isModelReady(context)) {
                return@withContext Result.failure(IllegalStateException("Model extracted but files incomplete"))
            }
            JarvisEventBus.emitWakeModelProgress(100, "Wake model ready (offline)", true)
            Result.success(targetDir)
        } catch (e: Exception) {
            tempZip.delete()
            JarvisEventBus.emitWakeModelProgress(0, "Model download error: ${e.message}", false)
            Result.failure(e)
        }
    }
}
