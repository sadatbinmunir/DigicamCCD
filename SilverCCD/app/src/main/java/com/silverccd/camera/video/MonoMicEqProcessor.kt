package com.silverccd.camera.video

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Emulates a 2012 compact camera mono electret condenser mic:
 * 160Hz high-pass wind cut + gentle 2.8kHz presence bump + soft analog saturation.
 */
class MonoMicEqProcessor(
    private val sampleRate: Int = 44100,
    private val crunchAmount: Float = 0.0f
) {

    private var audioRecord: AudioRecord? = null
    private val bufferSize: Int = AudioRecord.getMinBufferSize(
        sampleRate,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT
    ).coerceAtLeast(4096)

    // Simple 1st-order HPF + 1st-order LPF state
    private var prevIn = 0f
    private var prevHp = 0f
    private var prevLp = 0f

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        return runCatching {
            val rec = AudioRecord(
                MediaRecorder.AudioSource.CAMCORDER,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            rec.startRecording()
            audioRecord = rec
            true
        }.getOrDefault(false)
    }

    fun readProcessedPcm(dst: ShortArray): Int {
        val rec = audioRecord ?: return 0
        val count = rec.read(dst, 0, dst.size)
        if (count <= 0) return count

        val c = crunchAmount.coerceIn(0f, 1f)
        val hpAlpha = 0.977f - c * 0.035f // tighter band-pass for retro 2005 digicam mics
        val lpAlpha = 0.56f - c * 0.28f   // ~9kHz (720p) down to ~4kHz (240p)
        val drive = 1.45f + c * 1.15f
        for (i in 0 until count) {
            val x = dst[i] / 32768f
            val hp = hpAlpha * (prevHp + x - prevIn)
            prevIn = x
            prevHp = hp
            val lp = prevLp + lpAlpha * (hp - prevLp)
            prevLp = lp
            val limited = tanh(lp * drive)
            dst[i] = (limited * 32000f).toInt().coerceIn(-32768, 32767).toShort()
        }
        return count
    }

    fun stop() {
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
    }
}
