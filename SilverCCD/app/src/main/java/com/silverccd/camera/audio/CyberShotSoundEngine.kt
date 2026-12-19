package com.silverccd.camera.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class CyberShotSoundEngine(private val context: Context) {

    @Volatile
    var isMuted: Boolean = false

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private var startupId = 0
    private var zoomTickId = 0
    private var afLockId = 0
    private var shutterId = 0
    private var timerBeepNormalId = 0
    private var timerBeepUrgentId = 0

    init {
        val dir = File(context.cacheDir, "sfx").apply { mkdirs() }
        startupId = loadSynth(File(dir, "startup.wav"), synthStartupWhir())
        zoomTickId = loadSynth(File(dir, "zoom_tick.wav"), synthZoomTick())
        afLockId = loadSynth(File(dir, "af_lock.wav"), synthAfTwoToneBeep())
        shutterId = loadSynth(File(dir, "shutter.wav"), synthMechanicalShutter())
        timerBeepNormalId = loadSynth(File(dir, "timer_norm.wav"), synthTimerBeep(freq = 1880.0, durSec = 0.06))
        timerBeepUrgentId = loadSynth(File(dir, "timer_fast.wav"), synthTimerBeep(freq = 2480.0, durSec = 0.045))
    }

    fun playStartup() = play(startupId, 0.55f)
    fun playZoomTick() {
        play(zoomTickId, 0.45f)
        hapticClick(10)
    }

    fun playAfLock() {
        play(afLockId, 0.65f)
        hapticClick(18)
    }

    fun playShutter() {
        play(shutterId, 0.85f)
        hapticClick(30)
    }

    fun playTimerBeep(urgent: Boolean) {
        play(if (urgent) timerBeepUrgentId else timerBeepNormalId, if (urgent) 0.72f else 0.58f)
        hapticClick(if (urgent) 16 else 10)
    }

    private fun play(soundId: Int, volume: Float) {
        if (!isMuted && soundId != 0) {
            soundPool.play(soundId, volume, volume, 1, 0, 1.0f)
        }
    }

    private fun hapticClick(durationMs: Long) {
        if (isMuted || vibrator?.hasVibrator() != true) return
        vibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    fun release() {
        soundPool.release()
    }

    private fun loadSynth(target: File, pcm: ShortArray): Int {
        writeWav(target, pcm, 22050)
        return soundPool.load(target.absolutePath, 1)
    }

    private fun synthStartupWhir(): ShortArray {
        val sr = 22050
        val count = (sr * 0.24).toInt()
        return ShortArray(count) { i ->
            val t = i.toDouble() / sr
            val freq = 220.0 + 420.0 * (t / 0.24)
            val env = sin(PI * (t / 0.24)).coerceIn(0.0, 1.0)
            val sample = (sin(2.0 * PI * freq * t) * 0.5 + sin(2.0 * PI * (freq * 2.0) * t) * 0.2) * env
            (sample * 16000).toInt().toShort()
        }
    }

    private fun synthZoomTick(): ShortArray {
        val sr = 22050
        val count = (sr * 0.032).toInt()
        return ShortArray(count) { i ->
            val t = i.toDouble() / sr
            val env = exp(-t * 140.0)
            val sample = sin(2.0 * PI * 1450.0 * t) * env
            (sample * 14000).toInt().toShort()
        }
    }

    private fun synthAfTwoToneBeep(): ShortArray {
        val sr = 22050
        val count = (sr * 0.14).toInt()
        return ShortArray(count) { i ->
            val t = i.toDouble() / sr
            val freq = if (t < 0.065) 2093.0 else 2637.0 // crisp Sony C7 -> E7 chirp
            val localT = if (t < 0.065) t else t - 0.065
            val env = exp(-localT * 36.0)
            val sample = sin(2.0 * PI * freq * t) * env
            (sample * 15000).toInt().toShort()
        }
    }

    private fun synthMechanicalShutter(): ShortArray {
        val sr = 22050
        val count = (sr * 0.095).toInt()
        val rng = Random(2012)
        return ShortArray(count) { i ->
            val t = i.toDouble() / sr
            val click1 = exp(-t * 160.0) * (rng.nextDouble(-1.0, 1.0) * 0.65 + sin(2.0 * PI * 680.0 * t) * 0.35)
            val click2 = if (t > 0.042) {
                val dt = t - 0.042
                exp(-dt * 190.0) * (rng.nextDouble(-1.0, 1.0) * 0.55 + sin(2.0 * PI * 520.0 * dt) * 0.45)
            } else 0.0
            val mixed = (click1 + click2 * 0.85).coerceIn(-1.0, 1.0)
            (mixed * 26000).toInt().toShort()
        }
    }

    private fun synthTimerBeep(freq: Double, durSec: Double): ShortArray {
        val sr = 22050
        val count = (sr * durSec).toInt()
        return ShortArray(count) { i ->
            val t = i.toDouble() / sr
            val env = sin(PI * (t / durSec)).coerceIn(0.0, 1.0)
            val sample = sin(2.0 * PI * freq * t) * env
            (sample * 17000).toInt().toShort()
        }
    }

    private fun writeWav(file: File, pcm: ShortArray, sampleRate: Int) {
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(dataSize)
        }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            val buf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
            pcm.forEach { buf.putShort(it) }
            out.write(buf.array())
        }
    }
}
