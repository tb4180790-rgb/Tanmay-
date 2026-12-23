package com.example.data

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

private const val TAG = "AudioTrackProcessor"
private const val TARGET_SAMPLE_RATE = 44100
private const val TARGET_CHANNELS = 2
private const val AAC_BITRATE = 128_000
private const val CODEC_TIMEOUT_US = 10_000L

data class EncodedAacChunk(
    val data: ByteArray,
    val presentationTimeUs: Long,
    val flags: Int
)

data class PreparedAudioTrack(
    val format: MediaFormat,
    val chunks: List<EncodedAacChunk>
)

/**
 * Decodes user-selected MP3/WAV audio from a content Uri into 16-bit PCM,
 * loops or trims to match the exact video duration with a smooth 1s fade-out,
 * and encodes it to AAC-LC ready for MP4 muxing.
 */
object AudioTrackProcessor {

    fun prepareAacTrack(
        context: Context,
        audioUri: Uri,
        durationSeconds: Int
    ): PreparedAudioTrack? {
        return try {
            val decodedPcm = decodeUriToStereoPcm44k(context, audioUri, durationSeconds)
                ?: return null
            if (decodedPcm.isEmpty()) return null

            val totalSamplesPerChannel = TARGET_SAMPLE_RATE * durationSeconds
            val totalShortsNeeded = totalSamplesPerChannel * TARGET_CHANNELS
            val fittedPcm = loopTrimAndFade(decodedPcm, totalShortsNeeded)

            encodePcmToAac(fittedPcm)
        } catch (e: Exception) {
            Log.w(TAG, "Audio preparation failed; proceeding silently: ${e.message}")
            null
        }
    }

    private fun decodeUriToStereoPcm44k(
        context: Context,
        uri: Uri,
        maxSeconds: Int
    ): ShortArray? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || inputFormat == null) return null

            extractor.selectTrack(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return null
            var sourceSampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else TARGET_SAMPLE_RATE
            var sourceChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 1

            // Cap decoding to maxSeconds + 2s to keep memory small even for long songs
            val maxBytes = sourceSampleRate * sourceChannels * 2 * (maxSeconds + 2)
            val pcmOut = ByteArrayOutputStream()

            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                val buf = ByteBuffer.allocate(16 * 1024)
                while (pcmOut.size() < maxBytes) {
                    val read = extractor.readSampleData(buf, 0)
                    if (read < 0) break
                    val arr = ByteArray(read)
                    buf.position(0)
                    buf.get(arr, 0, read)
                    pcmOut.write(arr)
                    extractor.advance()
                }
            } else {
                decoder = MediaCodec.createDecoderByType(mime)
                decoder.configure(inputFormat, null, null, 0)
                decoder.start()

                val info = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                var eosRetries = 0

                while (!sawOutputEos && pcmOut.size() < maxBytes && eosRetries < 200) {
                    if (!sawInputEos) {
                        val inIdx = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx) ?: continue
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(
                                    inIdx, 0, 0, 0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                sawInputEos = true
                            } else {
                                decoder.queueInputBuffer(
                                    inIdx, 0, sampleSize,
                                    extractor.sampleTime.coerceAtLeast(0L), 0
                                )
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = decoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = decoder.outputFormat
                            if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sourceSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                sourceChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        outIdx >= 0 -> {
                            eosRetries = 0
                            val outBuf = decoder.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val chunk = ByteArray(info.size)
                                outBuf.get(chunk)
                                pcmOut.write(chunk)
                            }
                            decoder.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEos = true
                            }
                        }
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && sawInputEos -> {
                            eosRetries++
                        }
                    }
                }
            }

            val rawBytes = pcmOut.toByteArray()
            if (rawBytes.size < 4) return null

            val shortCount = rawBytes.size / 2
            val srcShorts = ShortArray(shortCount)
            ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(srcShorts)

            return resampleToStereo44k(srcShorts, sourceSampleRate, sourceChannels)
        } finally {
            try {
                decoder?.stop()
                decoder?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun resampleToStereo44k(
        src: ShortArray,
        srcRate: Int,
        srcChannels: Int
    ): ShortArray {
        val safeChannels = srcChannels.coerceAtLeast(1)
        val srcFrames = src.size / safeChannels
        if (srcFrames == 0) return ShortArray(0)

        if (srcRate == TARGET_SAMPLE_RATE && safeChannels == TARGET_CHANNELS) {
            return src
        }

        val ratio = srcRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        val dstFrames = (srcFrames / ratio).toInt().coerceAtLeast(1)
        val dst = ShortArray(dstFrames * TARGET_CHANNELS)

        for (i in 0 until dstFrames) {
            val srcPos = (i * ratio).toInt().coerceIn(0, srcFrames - 1)
            val base = srcPos * safeChannels
            val left = src[base]
            val right = if (safeChannels >= 2) src[base + 1] else left
            dst[i * 2] = left
            dst[i * 2 + 1] = right
        }
        return dst
    }

    private fun loopTrimAndFade(src: ShortArray, totalShortsNeeded: Int): ShortArray {
        val result = ShortArray(totalShortsNeeded)
        if (src.isEmpty()) return result

        var pos = 0
        while (pos < totalShortsNeeded) {
            val copyCount = min(src.size, totalShortsNeeded - pos)
            System.arraycopy(src, 0, result, pos, copyCount)
            pos += copyCount
        }

        // Smooth 1.0s fade-out at the end so the video finishes gracefully
        val fadeFrames = min(TARGET_SAMPLE_RATE, totalShortsNeeded / TARGET_CHANNELS)
        val totalFrames = totalShortsNeeded / TARGET_CHANNELS
        val fadeStart = totalFrames - fadeFrames
        for (f in fadeStart until totalFrames) {
            val factor = (totalFrames - f).toFloat() / fadeFrames.toFloat()
            val idx = f * TARGET_CHANNELS
            result[idx] = (result[idx] * factor).toInt().toShort()
            result[idx + 1] = (result[idx + 1] * factor).toInt().toShort()
        }
        return result
    }

    private fun encodePcmToAac(pcm: ShortArray): PreparedAudioTrack? {
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            TARGET_SAMPLE_RATE,
            TARGET_CHANNELS
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, AAC_BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val chunks = mutableListOf<EncodedAacChunk>()
        var outputFormat: MediaFormat? = null

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            val info = MediaCodec.BufferInfo()
            val pcmBytes = ByteArray(pcm.size * 2)
            ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)

            var byteOffset = 0
            var framesFed = 0L
            var sawInputEos = false
            var sawOutputEos = false
            var lastAudioPtsUs = 0L
            var eosRetries = 0

            while (!sawOutputEos && eosRetries < 200) {
                if (!sawInputEos) {
                    val inIdx = encoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx) ?: continue
                        inBuf.clear()
                        if (byteOffset >= pcmBytes.size) {
                            encoder.queueInputBuffer(
                                inIdx, 0, 0,
                                framesFed * 1_000_000L / TARGET_SAMPLE_RATE,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            sawInputEos = true
                        } else {
                            val chunkLen = min(inBuf.remaining(), pcmBytes.size - byteOffset)
                            inBuf.put(pcmBytes, byteOffset, chunkLen)
                            val ptsUs = framesFed * 1_000_000L / TARGET_SAMPLE_RATE
                            encoder.queueInputBuffer(inIdx, 0, chunkLen, ptsUs, 0)
                            byteOffset += chunkLen
                            framesFed += (chunkLen / (2 * TARGET_CHANNELS)).toLong()
                        }
                    }
                }

                val outIdx = encoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        outputFormat = encoder.outputFormat
                    }
                    outIdx >= 0 -> {
                        eosRetries = 0
                        val outBuf = encoder.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val data = ByteArray(info.size)
                            outBuf.get(data)
                            val safePts = info.presentationTimeUs.coerceAtLeast(lastAudioPtsUs)
                            lastAudioPtsUs = safePts
                            chunks.add(EncodedAacChunk(data, safePts, info.flags))
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && sawInputEos -> {
                        eosRetries++
                    }
                }
            }

            val finalFormat = outputFormat ?: return null
            return PreparedAudioTrack(finalFormat, chunks)
        } finally {
            try {
                encoder.stop()
                encoder.release()
            } catch (_: Exception) {
            }
        }
    }
}
