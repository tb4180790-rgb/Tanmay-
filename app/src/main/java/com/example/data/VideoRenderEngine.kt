package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import com.example.model.AspectRatioOption
import com.example.model.MotionType
import com.example.model.ScenePlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.min

private const val TAG = "VideoRenderEngine"
private const val FPS = 30
private const val CROSSFADE_SECONDS = 0.55f
private const val CODEC_TIMEOUT_US = 10_000L

data class VideoRenderResult(
    val outputFile: File,
    val hasAudio: Boolean,
    val audioWarning: String? = null
)

/**
 * Pure Android hardware/software H.264 MP4 encoder using MediaCodec (COLOR_FormatYUV420Flexible)
 * and MediaMuxer. Renders 30 FPS frames with smooth Ken Burns camera moves, alpha crossfade
 * transitions, Hindi/English StaticLayout subtitle pills, and optional AAC-LC music track.
 */
class VideoRenderEngine(private val context: Context) {

    suspend fun renderVideo(
        scenes: List<ScenePlan>,
        bitmaps: List<Bitmap>,
        aspectRatio: AspectRatioOption,
        durationSeconds: Int,
        showCaptions: Boolean,
        audioUri: Uri?,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): VideoRenderResult = withContext(Dispatchers.Default) {
        require(scenes.isNotEmpty() && bitmaps.size == scenes.size) {
            "Scene list and bitmaps must match and not be empty"
        }

        // Ensure even dimensions divisible by 16 for universal AVC encoder compatibility
        val width = (aspectRatio.width / 16) * 16
        val height = (aspectRatio.height / 16) * 16
        val totalFrames = durationSeconds * FPS
        val sceneCount = scenes.size
        val framesPerScene = totalFrames.toFloat() / sceneCount.toFloat()
        val crossfadeFrames = (CROSSFADE_SECONDS * FPS).toInt().coerceAtLeast(1)

        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        // Step 1: Optionally prepare AAC audio track
        var preparedAudio: PreparedAudioTrack? = null
        var audioWarning: String? = null
        if (audioUri != null) {
            onProgress(0.03f)
            preparedAudio = AudioTrackProcessor.prepareAacTrack(context, audioUri, durationSeconds)
            if (preparedAudio == null) {
                audioWarning = "Selected audio could not be decoded — exported silently"
            }
        }

        val frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)
        val pixelBuffer = IntArray(width * height)
        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val drawMatrix = Matrix()

        val captionTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = min(width, height) * 0.044f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(8f, 0f, 3f, Color.argb(180, 0, 0, 0))
        }
        val captionBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(175, 11, 15, 25)
        }
        val captionBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 129, 140, 248)
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        val bottomVignettePaint = Paint().apply {
            shader = LinearGradient(
                0f, height * 0.62f, 0f, height.toFloat(),
                intArrayOf(Color.TRANSPARENT, Color.argb(165, 11, 15, 25)),
                null,
                Shader.TileMode.CLAMP
            )
        }

        val encoder = createAvcEncoder(width, height)
        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var videoTrackIndex = -1
        var audioTrackIndex = -1
        var lastVideoPtsUs = 0L
        var lastAudioPtsUs = 0L

        try {
            val bufferInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                var eosRetries = 0
                while (eosRetries < 250) {
                    val outIndex = encoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                            eosRetries++
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            eosRetries = 0
                            if (muxerStarted) {
                                Log.w(TAG, "Encoder output format changed after muxer started; ignoring")
                                continue
                            }
                            videoTrackIndex = muxer.addTrack(encoder.outputFormat)
                            preparedAudio?.let {
                                audioTrackIndex = muxer.addTrack(it.format)
                            }
                            muxer.start()
                            muxerStarted = true
                        }
                        outIndex >= 0 -> {
                            eosRetries = 0
                            val encodedData = encoder.getOutputBuffer(outIndex)
                                ?: throw IllegalStateException("Encoder output buffer was null")
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                bufferInfo.size = 0
                            }
                            if (bufferInfo.size != 0 && muxerStarted) {
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                val safePts = bufferInfo.presentationTimeUs.coerceAtLeast(lastVideoPtsUs)
                                lastVideoPtsUs = safePts
                                bufferInfo.presentationTimeUs = safePts
                                muxer.writeSampleData(videoTrackIndex, encodedData, bufferInfo)
                            }
                            encoder.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                break
                            }
                        }
                    }
                }
            }

            // Step 2: Render and encode all video frames
            for (frameIdx in 0 until totalFrames) {
                currentCoroutineContext().ensureActive()

                val rawScenePos = frameIdx / framesPerScene
                val sceneIdx = rawScenePos.toInt().coerceIn(0, sceneCount - 1)
                val localFrame = frameIdx - (sceneIdx * framesPerScene)
                val sceneProgress = (localFrame / framesPerScene).coerceIn(0f, 1f)

                frameCanvas.drawColor(Color.BLACK)

                // Draw primary scene with smooth Ken Burns camera move
                drawKenBurnsBitmap(
                    canvas = frameCanvas,
                    bitmap = bitmaps[sceneIdx],
                    targetW = width,
                    targetH = height,
                    motion = scenes[sceneIdx].motionType,
                    progress = sceneProgress,
                    alpha = 255,
                    paint = bitmapPaint,
                    matrix = drawMatrix
                )

                // Smooth crossfade from previous scene during start of current scene
                if (sceneIdx > 0 && localFrame < crossfadeFrames) {
                    val blend = (localFrame / crossfadeFrames.toFloat()).coerceIn(0f, 1f)
                    val easedBlend = smoothStep(blend)
                    val prevAlpha = ((1f - easedBlend) * 255f).toInt().coerceIn(0, 255)
                    if (prevAlpha > 2) {
                        drawKenBurnsBitmap(
                            canvas = frameCanvas,
                            bitmap = bitmaps[sceneIdx - 1],
                            targetW = width,
                            targetH = height,
                            motion = scenes[sceneIdx - 1].motionType,
                            progress = 1f,
                            alpha = prevAlpha,
                            paint = bitmapPaint,
                            matrix = drawMatrix
                        )
                    }
                }

                // Subtle bottom vignette + Hindi/English animated caption pill
                if (showCaptions && scenes[sceneIdx].caption.isNotBlank()) {
                    frameCanvas.drawRect(0f, height * 0.62f, width.toFloat(), height.toFloat(), bottomVignettePaint)
                    val captionAlpha = when {
                        sceneProgress < 0.14f -> smoothStep(sceneProgress / 0.14f)
                        sceneProgress > 0.88f -> smoothStep((1f - sceneProgress) / 0.12f)
                        else -> 1f
                    }
                    drawCaptionPill(
                        canvas = frameCanvas,
                        caption = scenes[sceneIdx].caption,
                        width = width,
                        height = height,
                        alphaFraction = captionAlpha,
                        textPaint = captionTextPaint,
                        bgPaint = captionBgPaint,
                        borderPaint = captionBorderPaint
                    )
                }

                // Push frame into MediaCodec input buffer (YUV420Flexible)
                var inputIndex = -1
                var dequeueRetries = 0
                while (inputIndex < 0 && dequeueRetries < 200) {
                    currentCoroutineContext().ensureActive()
                    inputIndex = encoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inputIndex < 0) {
                        drainEncoder(false)
                        dequeueRetries++
                    }
                }
                if (inputIndex < 0) {
                    throw IllegalStateException("Video encoder input buffer timed out")
                }

                val ptsUs = frameIdx * 1_000_000L / FPS
                val inputImage = runCatching { encoder.getInputImage(inputIndex) }.getOrNull()
                if (inputImage != null && inputImage.planes.size >= 3) {
                    frameBitmap.getPixels(pixelBuffer, 0, width, 0, 0, width, height)
                    writeArgbToYuv420Image(pixelBuffer, width, height, inputImage)
                    val bufSize = (width * height * 3 / 2)
                    encoder.queueInputBuffer(inputIndex, 0, bufSize, ptsUs, 0)
                } else {
                    val inBuf = encoder.getInputBuffer(inputIndex)
                        ?: throw IllegalStateException("Both input image and buffer were null")
                    frameBitmap.getPixels(pixelBuffer, 0, width, 0, 0, width, height)
                    val colorFmt = runCatching {
                        encoder.inputFormat.getInteger(MediaFormat.KEY_COLOR_FORMAT)
                    }.getOrDefault(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
                    val written = if (colorFmt == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) {
                        writeArgbToI420Buffer(pixelBuffer, width, height, inBuf)
                    } else {
                        writeArgbToNv12Buffer(pixelBuffer, width, height, inBuf)
                    }
                    encoder.queueInputBuffer(inputIndex, 0, written, ptsUs, 0)
                }

                drainEncoder(false)

                if (frameIdx % 4 == 0 || frameIdx == totalFrames - 1) {
                    val videoRatio = (frameIdx + 1).toFloat() / totalFrames.toFloat()
                    val base = if (audioUri != null) 0.05f else 0f
                    onProgress(base + videoRatio * (if (preparedAudio != null) 0.87f else 0.94f))
                }
            }

            // Signal end of video stream
            var eosIndex = -1
            var eosRetries = 0
            while (eosIndex < 0 && eosRetries < 150) {
                eosIndex = encoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (eosIndex < 0) {
                    drainEncoder(false)
                    eosRetries++
                }
            }
            if (eosIndex >= 0) {
                encoder.queueInputBuffer(
                    eosIndex, 0, 0,
                    totalFrames * 1_000_000L / FPS,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                )
            }
            drainEncoder(true)

            // Step 3: Write AAC audio samples if available
            if (preparedAudio != null && muxerStarted && audioTrackIndex >= 0) {
                val audioInfo = MediaCodec.BufferInfo()
                preparedAudio.chunks.forEachIndexed { idx, chunk ->
                    currentCoroutineContext().ensureActive()
                    val safePts = chunk.presentationTimeUs.coerceAtLeast(lastAudioPtsUs)
                    lastAudioPtsUs = safePts
                    audioInfo.set(0, chunk.data.size, safePts, chunk.flags)
                    runCatching {
                        muxer.writeSampleData(audioTrackIndex, ByteBuffer.wrap(chunk.data), audioInfo)
                    }.onFailure { err ->
                        Log.w(TAG, "Skipped bad audio sample: ${err.message}")
                    }
                    if (idx % 20 == 0) {
                        val audioRatio = (idx + 1).toFloat() / preparedAudio.chunks.size.coerceAtLeast(1)
                        onProgress(0.92f + audioRatio * 0.07f)
                    }
                }
            }

            // Stop muxer explicitly before checking output file size
            if (muxerStarted) {
                muxer.stop()
                muxerStarted = false
            }
            if (!outputFile.exists() || outputFile.length() < 1024L) {
                throw IllegalStateException("Rendered MP4 file was empty or incomplete")
            }

            onProgress(1f)
            VideoRenderResult(
                outputFile = outputFile,
                hasAudio = preparedAudio != null && audioTrackIndex >= 0,
                audioWarning = audioWarning
            )
        } catch (e: CancellationException) {
            if (outputFile.exists()) outputFile.delete()
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Video rendering failed", e)
            if (outputFile.exists()) outputFile.delete()
            throw e
        } finally {
            frameBitmap.recycle()
            try {
                encoder.stop()
            } catch (_: Exception) {
            }
            try {
                encoder.release()
            } catch (_: Exception) {
            }
            try {
                if (muxerStarted) muxer.stop()
            } catch (_: Exception) {
            }
            try {
                muxer.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun createAvcEncoder(width: Int, height: Int): MediaCodec {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val candidates = list.codecInfos.filter {
            it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
        }
        // Prefer standard Google software encoder last or as safe fallback if hardware codecs reject config
        val ordered = candidates.sortedBy { info ->
            when {
                info.name.contains("c2.android.avc", ignoreCase = true) -> 1
                info.name.contains("OMX.google.h264", ignoreCase = true) -> 2
                else -> 0
            }
        }

        val colorFormats = intArrayOf(
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
        )

        for (info in ordered) {
            val caps = runCatching { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull()
                ?: continue
            val videoCaps = caps.videoCapabilities
            if (videoCaps != null && !videoCaps.isSizeSupported(width, height)) {
                continue
            }
            val safeBitrate = videoCaps?.bitrateRange?.clamp(3_600_000) ?: 3_000_000
            for (colorFmt in colorFormats) {
                if (colorFmt != MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible &&
                    !caps.colorFormats.contains(colorFmt)
                ) {
                    continue
                }
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFmt)
                    setInteger(MediaFormat.KEY_BIT_RATE, safeBitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                var codec: MediaCodec? = null
                try {
                    codec = MediaCodec.createByCodecName(info.name)
                    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    codec.start()
                    Log.d(TAG, "Configured AVC encoder: ${info.name} (fmt=$colorFmt, br=$safeBitrate)")
                    return codec
                } catch (e: Exception) {
                    Log.w(TAG, "Encoder ${info.name} (fmt=$colorFmt) rejected config: ${e.message}")
                    runCatching { codec?.release() }
                }
            }
        }

        val fallback = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        fallback.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        fallback.start()
        return fallback
    }

    private fun drawKenBurnsBitmap(
        canvas: Canvas,
        bitmap: Bitmap,
        targetW: Int,
        targetH: Int,
        motion: MotionType,
        progress: Float,
        alpha: Int,
        paint: Paint,
        matrix: Matrix
    ) {
        val t = smoothStep(progress)
        val baseScale = maxOf(
            targetW.toFloat() / bitmap.width.toFloat(),
            targetH.toFloat() / bitmap.height.toFloat()
        )

        val scale: Float
        val panXFraction: Float
        when (motion) {
            MotionType.ZOOM_IN -> {
                scale = baseScale * (1.0f + 0.14f * t)
                panXFraction = 0f
            }
            MotionType.ZOOM_OUT -> {
                scale = baseScale * (1.14f - 0.14f * t)
                panXFraction = 0f
            }
            MotionType.PAN_LEFT -> {
                scale = baseScale * 1.14f
                panXFraction = 0.045f - 0.09f * t
            }
            MotionType.PAN_RIGHT -> {
                scale = baseScale * 1.14f
                panXFraction = -0.045f + 0.09f * t
            }
        }

        val scaledW = bitmap.width * scale
        val scaledH = bitmap.height * scale
        val dx = (targetW - scaledW) / 2f + (targetW * panXFraction)
        val dy = (targetH - scaledH) / 2f

        matrix.reset()
        matrix.postScale(scale, scale)
        matrix.postTranslate(dx, dy)

        paint.alpha = alpha
        canvas.drawBitmap(bitmap, matrix, paint)
    }

    private fun drawCaptionPill(
        canvas: Canvas,
        caption: String,
        width: Int,
        height: Int,
        alphaFraction: Float,
        textPaint: TextPaint,
        bgPaint: Paint,
        borderPaint: Paint
    ) {
        val alphaInt = (alphaFraction * 255f).toInt().coerceIn(0, 255)
        if (alphaInt < 6) return

        val maxTextW = (width * 0.80f).toInt().coerceAtLeast(120)
        textPaint.alpha = alphaInt
        val layout = StaticLayout.Builder
            .obtain(caption.trim(), 0, caption.trim().length, textPaint, maxTextW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(4f, 1.12f)
            .setMaxLines(3)
            .build()

        val padH = 28f
        val padV = 18f
        val contentW = (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: maxTextW.toFloat()
        val pillW = (contentW + padH * 2f).coerceAtMost(width * 0.90f)
        val pillH = layout.height + padV * 2f
        val liftOffset = (1f - alphaFraction) * 18f
        val left = (width - pillW) / 2f
        val bottom = height - (height * 0.085f) + liftOffset
        val top = bottom - pillH
        val rect = RectF(left, top, left + pillW, bottom)

        bgPaint.alpha = (alphaFraction * 185f).toInt()
        borderPaint.alpha = (alphaFraction * 110f).toInt()
        canvas.drawRoundRect(rect, 24f, 24f, bgPaint)
        canvas.drawRoundRect(rect, 24f, 24f, borderPaint)

        canvas.save()
        canvas.translate((width - maxTextW) / 2f, top + padV)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun writeArgbToYuv420Image(argb: IntArray, width: Int, height: Int, image: Image) {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yLimit = yBuf.capacity()
        val uLimit = uBuf.capacity()
        val vLimit = vBuf.capacity()

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        val safeW = min(width, image.width)
        val safeH = min(height, image.height)

        for (row in 0 until safeH) {
            val yRowOffset = row * yRowStride
            val rowPixelOffset = row * width
            for (col in 0 until safeW) {
                val color = argb[rowPixelOffset + col]
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF

                val y = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235)
                val yIdx = yRowOffset + col * yPixelStride
                if (yIdx in 0 until yLimit) {
                    yBuf.put(yIdx, y.toByte())
                }

                if ((row and 1) == 0 && (col and 1) == 0) {
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    val chromaRow = row shr 1
                    val chromaCol = col shr 1
                    val uIdx = chromaRow * uRowStride + chromaCol * uPixelStride
                    val vIdx = chromaRow * vRowStride + chromaCol * vPixelStride
                    if (uIdx in 0 until uLimit) uBuf.put(uIdx, u.toByte())
                    if (vIdx in 0 until vLimit) vBuf.put(vIdx, v.toByte())
                }
            }
        }
    }

    private fun writeArgbToNv12Buffer(
        argb: IntArray,
        width: Int,
        height: Int,
        buffer: ByteBuffer
    ): Int {
        buffer.clear()
        val cap = buffer.capacity()
        val ySize = width * height
        var uvIndex = ySize
        for (row in 0 until height) {
            for (col in 0 until width) {
                val color = argb[row * width + col]
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF

                val y = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235)
                val yIdx = row * width + col
                if (yIdx < cap) buffer.put(yIdx, y.toByte())

                if ((row and 1) == 0 && (col and 1) == 0 && uvIndex + 1 < cap) {
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    buffer.put(uvIndex++, u.toByte())
                    buffer.put(uvIndex++, v.toByte())
                }
            }
        }
        return min(cap, ySize + (width * height / 2))
    }

    private fun writeArgbToI420Buffer(
        argb: IntArray,
        width: Int,
        height: Int,
        buffer: ByteBuffer
    ): Int {
        buffer.clear()
        val cap = buffer.capacity()
        val ySize = width * height
        val chromaSize = ySize / 4
        var uIndex = ySize
        var vIndex = ySize + chromaSize
        for (row in 0 until height) {
            for (col in 0 until width) {
                val color = argb[row * width + col]
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF

                val y = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235)
                val yIdx = row * width + col
                if (yIdx < cap) buffer.put(yIdx, y.toByte())

                if ((row and 1) == 0 && (col and 1) == 0) {
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240)
                    if (uIndex < cap) buffer.put(uIndex++, u.toByte())
                    if (vIndex < cap) buffer.put(vIndex++, v.toByte())
                }
            }
        }
        return min(cap, ySize + chromaSize * 2)
    }

    private fun smoothStep(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }
}
