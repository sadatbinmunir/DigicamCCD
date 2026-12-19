package com.silverccd.camera.video

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLSurface
import android.util.Log
import android.view.Surface
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.VideoQualityPreset
import com.silverccd.camera.gl.CyberShaderPipeline
import com.silverccd.camera.gl.EglCore
import com.silverccd.camera.gl.PipelineInputTextures
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class Video720pRecorder(private val context: Context) {

    companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
        const val BITRATE = 7_500_000
        const val FPS = 30
    }

    @Volatile
    var actualActivePreset: VideoQualityPreset = VideoQualityPreset.HD_720P
        private set

    private var lastFrameNs: Long = 0L

    private val isRecording = AtomicBoolean(false)
    private val encoderExecutor = Executors.newSingleThreadExecutor { Thread(it, "SilverCcdVideoEnc") }

    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var inputSurface: Surface? = null

    private var eglCore: EglCore? = null
    private var eglSurface: EGLSurface? = null
    private var pipeline: CyberShaderPipeline? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var startTimeNs = 0L
    private var outputFile: File? = null
    private var micProcessor: MonoMicEqProcessor? = null
    private var audioThread: Thread? = null

    fun resolveSafePreset(requested: VideoQualityPreset): VideoQualityPreset {
        val candidates = when (requested) {
            VideoQualityPreset.RETRO_240P -> listOf(
                VideoQualityPreset.RETRO_240P,
                VideoQualityPreset.VGA_480P,
                VideoQualityPreset.HD_720P
            )
            VideoQualityPreset.VGA_480P -> listOf(
                VideoQualityPreset.VGA_480P,
                VideoQualityPreset.HD_720P
            )
            VideoQualityPreset.HD_720P -> listOf(
                VideoQualityPreset.HD_720P
            )
        }

        val avcEncoders = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                info.isEncoder && info.supportedTypes.any {
                    it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true)
                }
            }
        }.getOrDefault(emptyList())

        val primaryCaps = avcEncoders.mapNotNull { info ->
            runCatching { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull()
        }.let { allCaps ->
            allCaps.firstOrNull { caps ->
                caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            } ?: allCaps.firstOrNull()
        } ?: return requested

        val videoCaps = primaryCaps.videoCapabilities ?: return requested

        for (candidate in candidates) {
            val sizeOk = runCatching {
                videoCaps.isSizeSupported(candidate.width, candidate.height)
            }.getOrDefault(false)
            val bitrateOk = videoCaps.bitrateRange?.contains(candidate.bitrate) ?: true
            val rateOk = if (sizeOk) {
                runCatching {
                    videoCaps.areSizeAndRateSupported(
                        candidate.width,
                        candidate.height,
                        candidate.fps.toDouble()
                    )
                }.getOrDefault(true)
            } else {
                false
            }
            if (sizeOk && bitrateOk && rateOk) {
                if (candidate != requested) {
                    Log.w(
                        "SilverCCD",
                        "Video preset ${requested.badge} unsupported by H.264 encoder; falling back to ${candidate.badge}"
                    )
                }
                return candidate
            }
        }

        for (candidate in candidates) {
            val sizeOk = runCatching {
                videoCaps.isSizeSupported(candidate.width, candidate.height)
            }.getOrDefault(false)
            val bitrateOk = videoCaps.bitrateRange?.contains(candidate.bitrate) ?: true
            if (sizeOk && bitrateOk) {
                if (candidate != requested) {
                    Log.w(
                        "SilverCCD",
                        "Video preset ${requested.badge} rate rejected; falling back to ${candidate.badge}"
                    )
                }
                return candidate
            }
        }

        Log.w(
            "SilverCCD",
            "Video preset ${requested.badge} rejected by H.264 capabilities; falling back to ${VideoQualityPreset.HD_720P.badge}"
        )
        return VideoQualityPreset.HD_720P
    }

    fun start(
        sharedGlContext: EGLContext,
        targetFile: File,
        recordAudio: Boolean,
        preset: VideoQualityPreset = VideoQualityPreset.HD_720P
    ): Boolean {
        if (isRecording.get()) return false
        val resolvedPreset = resolveSafePreset(preset)
        actualActivePreset = resolvedPreset
        lastFrameNs = 0L
        outputFile = targetFile
        targetFile.parentFile?.mkdirs()

        val vFormat = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            resolvedPreset.width,
            resolvedPreset.height
        ).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, resolvedPreset.bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, resolvedPreset.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val vCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        vCodec.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = vCodec.createInputSurface()
        vCodec.start()
        videoCodec = vCodec
        inputSurface = surface

        muxer = MediaMuxer(targetFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        videoTrackIndex = -1
        audioTrackIndex = -1
        muxerStarted = false
        startTimeNs = System.nanoTime()

        if (recordAudio) {
            val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, resolvedPreset.audioBitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            val aCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            aCodec.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aCodec.start()
            audioCodec = aCodec

            val mic = MonoMicEqProcessor(44100, resolvedPreset.micCrunch)
            if (mic.start()) {
                micProcessor = mic
            } else {
                mic.stop()
                audioCodec?.stop()
                audioCodec?.release()
                audioCodec = null
            }
        }

        isRecording.set(true)

        encoderExecutor.execute {
            val core = EglCore(sharedGlContext, recordable = true)
            val eglSurf = core.createWindowSurface(surface)
            core.makeCurrent(eglSurf)
            eglCore = core
            eglSurface = eglSurf
            pipeline = CyberShaderPipeline(context, enableOesInput = true)
        }

        if (audioCodec != null && micProcessor != null) {
            audioThread = Thread({ pumpAudioLoop() }, "SilverCcdAudioEnc").apply { start() }
        }
        return true
    }

    fun onVideoFrame(
        oesTexId: Int,
        texMatrix: FloatArray,
        mvpMatrix: FloatArray,
        sourceW: Int,
        sourceH: Int,
        params: DevelopParameters,
        iso: Int,
        digitalZoomCrop: Float,
        maskTexId: Int = 0,
        hasMask: Boolean = false,
        pipTexId: Int = 0,
        hasPip: Boolean = false
    ) {
        if (!isRecording.get()) return
        val active = actualActivePreset
        val ptsNs = System.nanoTime() - startTimeNs
        val minIntervalNs = 1_000_000_000L / active.fps.coerceAtLeast(10)
        if (lastFrameNs != 0L && (ptsNs - lastFrameNs) < minIntervalNs) {
            return
        }
        lastFrameNs = ptsNs
        val outW = active.width
        val outH = active.height
        encoderExecutor.execute {
            if (!isRecording.get()) return@execute
            val core = eglCore ?: return@execute
            val surf = eglSurface ?: return@execute
            val pipe = pipeline ?: return@execute

            core.makeCurrent(surf)
            val input = PipelineInputTextures(
                inputKind = 0,
                sourceWidth = sourceW,
                sourceHeight = sourceH,
                oesTexId = oesTexId,
                maskTexId = maskTexId,
                hasMask = hasMask && maskTexId != 0,
                pipTexId = pipTexId,
                hasPipFrame = hasPip && pipTexId != 0,
                texMatrix = texMatrix,
                mvpMatrix = mvpMatrix
            )
            pipe.render(
                targetFboId = 0,
                outputWidth = outW,
                outputHeight = outH,
                input = input,
                params = params,
                iso = iso,
                isLcdPreview = false,
                flipYForBitmapReadback = false,
                timestampMs = System.currentTimeMillis(),
                digitalZoomCrop = digitalZoomCrop
            )
            core.setPresentationTime(surf, ptsNs)
            core.swapBuffers(surf)
            drainVideoEncoder(endOfStream = false)
        }
    }

    fun stop(): File? {
        if (!isRecording.getAndSet(false)) return null
        runCatching { audioThread?.join(1200) }
        audioThread = null
        micProcessor?.stop()
        micProcessor = null

        val done = java.util.concurrent.CountDownLatch(1)
        encoderExecutor.execute {
            runCatching {
                videoCodec?.signalEndOfInputStream()
                drainVideoEncoder(endOfStream = true)
            }
            releaseGlResources()
            done.countDown()
        }
        runCatching { done.await() }

        synchronized(this) {
            runCatching { videoCodec?.stop(); videoCodec?.release() }
            runCatching { audioCodec?.stop(); audioCodec?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            videoCodec = null
            audioCodec = null
            muxer = null
            inputSurface?.release()
            inputSurface = null
        }
        return outputFile
    }

    private fun pumpAudioLoop() {
        val pcm = ShortArray(1024)
        val info = MediaCodec.BufferInfo()
        var samplesWritten = 0L

        while (isRecording.get()) {
            val aCodec = audioCodec ?: break
            val mic = micProcessor ?: break
            val read = mic.readProcessedPcm(pcm)
            if (read > 0) {
                val inIdx = aCodec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val inBuf = aCodec.getInputBuffer(inIdx)!!
                    inBuf.clear()
                    for (i in 0 until read) {
                        inBuf.putShort(pcm[i])
                    }
                    val ptsUs = (samplesWritten * 1_000_000L) / 44100L
                    samplesWritten += read
                    aCodec.queueInputBuffer(inIdx, 0, read * 2, ptsUs, 0)
                }
            }
            drainAudioEncoder(aCodec, info, endOfStream = false)
        }

        audioCodec?.let { aCodec ->
            val inIdx = aCodec.dequeueInputBuffer(10_000)
            if (inIdx >= 0) {
                aCodec.queueInputBuffer(inIdx, 0, 0, (samplesWritten * 1_000_000L) / 44100L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainAudioEncoder(aCodec, info, endOfStream = true)
        }
    }

    private fun drainVideoEncoder(endOfStream: Boolean) {
        val codec = videoCodec ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIdx = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
            if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) break
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(this) {
                    if (videoTrackIndex == -1) {
                        videoTrackIndex = muxer!!.addTrack(codec.outputFormat)
                        tryStartMuxerLocked()
                    }
                }
            } else if (outIdx >= 0) {
                val buf = codec.getOutputBuffer(outIdx) ?: continue
                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                    synchronized(this) {
                        if (muxerStarted && videoTrackIndex >= 0) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            muxer?.writeSampleData(videoTrackIndex, buf, info)
                        }
                    }
                }
                codec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
    }

    private fun drainAudioEncoder(codec: MediaCodec, info: MediaCodec.BufferInfo, endOfStream: Boolean) {
        while (true) {
            val outIdx = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
            if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) break
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(this) {
                    if (audioTrackIndex == -1) {
                        audioTrackIndex = muxer!!.addTrack(codec.outputFormat)
                        tryStartMuxerLocked()
                    }
                }
            } else if (outIdx >= 0) {
                val buf = codec.getOutputBuffer(outIdx) ?: continue
                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                    synchronized(this) {
                        if (muxerStarted && audioTrackIndex >= 0) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            muxer?.writeSampleData(audioTrackIndex, buf, info)
                        }
                    }
                }
                codec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
    }

    private fun tryStartMuxerLocked() {
        if (muxerStarted) return
        val needsAudio = audioCodec != null
        if (videoTrackIndex >= 0 && (!needsAudio || audioTrackIndex >= 0)) {
            muxer?.start()
            muxerStarted = true
        }
    }

    private fun releaseGlResources() {
        pipeline?.release()
        pipeline = null
        eglSurface?.let { eglCore?.destroySurface(it) }
        eglSurface = null
        eglCore?.release()
        eglCore = null
    }
}
