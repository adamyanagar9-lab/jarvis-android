package com.jarvis.assistant.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Lightweight PCM audio synthesizer for Iron Man HUD chimes (zero asset bloat).
 */
object JarvisSoundEffects {

    private const val SAMPLE_RATE = 22050

    fun playWakeChime() {
        playAsync {
            val samples = synthesizeSweep(
                durationMs = 190,
                startHz = 520.0,
                endHz = 1040.0,
                overtoneRatio = 1.5,
                gain = 0.22
            )
            writePcm(samples)
        }
    }

    fun playSleepChime() {
        playAsync {
            val samples = synthesizeSweep(
                durationMs = 210,
                startHz = 760.0,
                endHz = 340.0,
                overtoneRatio = 0.5,
                gain = 0.18
            )
            writePcm(samples)
        }
    }

    fun playActionBlip() {
        playAsync {
            val samples = synthesizeSweep(
                durationMs = 70,
                startHz = 980.0,
                endHz = 1220.0,
                overtoneRatio = 1.0,
                gain = 0.14
            )
            writePcm(samples)
        }
    }

    private fun synthesizeSweep(
        durationMs: Int,
        startHz: Double,
        endHz: Double,
        overtoneRatio: Double,
        gain: Double
    ): ShortArray {
        val count = (SAMPLE_RATE * durationMs) / 1000
        val buf = ShortArray(count)
        var phase = 0.0
        var phase2 = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / count
            val freq = startHz + (endHz - startHz) * t
            phase += 2.0 * PI * freq / SAMPLE_RATE
            phase2 += 2.0 * PI * (freq * overtoneRatio) / SAMPLE_RATE
            val env = sin(PI * t) * exp(-1.6 * t)
            val sample = (0.72 * sin(phase) + 0.28 * sin(phase2)) * env * gain
            buf[i] = (sample * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return buf
    }

    private fun writePcm(samples: ShortArray) {
        val byteLen = samples.size * 2
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(byteLen)
            .build()

        try {
            track.write(samples, 0, samples.size)
            track.play()
            Thread.sleep((samples.size * 1000L / SAMPLE_RATE) + 30L)
        } catch (_: Exception) {
        } finally {
            try {
                track.stop()
                track.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun playAsync(block: () -> Unit) {
        thread(start = true, name = "JarvisSfx") {
            block()
        }
    }
}
