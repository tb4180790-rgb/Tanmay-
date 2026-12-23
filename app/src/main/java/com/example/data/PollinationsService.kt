package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import com.example.model.AspectRatioOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.random.Random

private const val TAG = "PollinationsService"
private const val IMAGE_TIMEOUT_SECONDS = 25L
private const val MAX_RETRIES = 3

data class GeneratedImageResult(
    val bitmap: Bitmap,
    val usedSeed: Int,
    val isFallbackFrame: Boolean
)

/**
 * Fetches free AI artwork from Pollinations.ai Flux endpoint with strict 25s timeouts,
 * exponential backoff retries using a fresh random seed, bitmap validation, and a
 * graceful styled fallback gradient frame so video generation always succeeds.
 */
class PollinationsService(
    private val isNetworkAvailable: () -> Boolean = { true }
) {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(IMAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun fetchImage(
        prompt: String,
        captionForFallback: String,
        aspectRatio: AspectRatioOption,
        initialSeed: Int,
        sceneNumber: Int = 1,
        onRetry: (attempt: Int, maxAttempts: Int) -> Unit = { _, _ -> }
    ): GeneratedImageResult = withContext(Dispatchers.IO) {
        val targetW = aspectRatio.width
        val targetH = aspectRatio.height
        val sanitizedPrompt = prompt.replace(Regex("\\s+"), " ").trim().take(380)

        if (!isNetworkAvailable()) {
            val offlineBitmap = generateFallbackFrame(
                width = targetW,
                height = targetH,
                caption = captionForFallback.ifBlank { sanitizedPrompt },
                sceneIndex = sceneNumber - 1
            )
            return@withContext GeneratedImageResult(
                bitmap = offlineBitmap,
                usedSeed = initialSeed,
                isFallbackFrame = true
            )
        }

        var currentSeed = initialSeed
        for (attempt in 1..MAX_RETRIES) {
            try {
                if (attempt > 1) {
                    onRetry(attempt, MAX_RETRIES)
                    val backoffMs = (800L * (1L shl (attempt - 2))).coerceAtMost(3500L)
                    delay(backoffMs)
                    currentSeed = abs(Random.nextInt(1_000, 999_999))
                }

                val url = buildPollinationsUrl(
                    prompt = sanitizedPrompt,
                    width = targetW,
                    height = targetH,
                    seed = currentSeed
                )

                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "FreeVidAI-Android/1.0")
                    .header("Accept", "image/*")
                    .get()
                    .build()

                val bytes = client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("HTTP ${response.code} from Pollinations")
                    }
                    val contentType = response.header("Content-Type").orEmpty()
                    if (contentType.isNotBlank() && !contentType.startsWith("image/", ignoreCase = true)) {
                        throw IllegalStateException("Unexpected Content-Type: $contentType")
                    }
                    response.body?.bytes() ?: throw IllegalStateException("Empty image body")
                }

                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: throw IllegalStateException("Failed to decode image bytes")

                val scaled = centerCropScale(decoded, targetW, targetH)
                if (scaled !== decoded) {
                    decoded.recycle()
                }
                return@withContext GeneratedImageResult(
                    bitmap = scaled,
                    usedSeed = currentSeed,
                    isFallbackFrame = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Pollinations fetch attempt $attempt/$MAX_RETRIES failed: ${e.message}")
            }
        }

        // All retries exhausted — generate a rich cinematic fallback gradient bitmap
        val fallbackBitmap = generateFallbackFrame(
            width = targetW,
            height = targetH,
            caption = captionForFallback.ifBlank { sanitizedPrompt },
            sceneIndex = sceneNumber - 1
        )
        GeneratedImageResult(
            bitmap = fallbackBitmap,
            usedSeed = currentSeed,
            isFallbackFrame = true
        )
    }

    fun buildPollinationsUrl(
        prompt: String,
        width: Int,
        height: Int,
        seed: Int
    ): String {
        val encoded = URLEncoder.encode(prompt, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "https://image.pollinations.ai/prompt/$encoded?width=$width&height=$height&seed=$seed&nologo=true&model=flux"
    }

    fun saveBitmapAsPng(bitmap: Bitmap, destination: File): Boolean {
        return try {
            destination.parentFile?.mkdirs()
            FileOutputStream(destination).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save PNG to ${destination.path}", e)
            false
        }
    }

    fun generateFallbackFrame(
        width: Int,
        height: Int,
        caption: String,
        sceneIndex: Int
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val palettes = listOf(
            intArrayOf(0xFF0B0F19.toInt(), 0xFF1E1B4B.toInt(), 0xFF4F46E5.toInt()),
            intArrayOf(0xFF0F172A.toInt(), 0xFF3B0764.toInt(), 0xFF9333EA.toInt()),
            intArrayOf(0xFF0B1120.toInt(), 0xFF164E63.toInt(), 0xFF6366F1.toInt()),
            intArrayOf(0xFF111827.toInt(), 0xFF312E81.toInt(), 0xFFA855F7.toInt())
        )
        val palette = palettes[abs(sceneIndex) % palettes.size]

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                palette,
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Atmospheric radial glow orbs
        val orb1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width * 0.25f, height * 0.3f, maxOf(width, height) * 0.45f,
                intArrayOf(Color.argb(120, 99, 102, 241), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(width * 0.25f, height * 0.3f, maxOf(width, height) * 0.45f, orb1)

        val orb2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width * 0.78f, height * 0.68f, maxOf(width, height) * 0.4f,
                intArrayOf(Color.argb(110, 168, 85, 247), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(width * 0.78f, height * 0.68f, maxOf(width, height) * 0.4f, orb2)

        // Subtle frame lines
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(38, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        val inset = minOf(width, height) * 0.08f
        canvas.drawRoundRect(
            inset, inset, width - inset, height - inset,
            28f, 28f, ringPaint
        )

        // Scene badge text
        val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 199, 210, 254)
            textSize = minOf(width, height) * 0.036f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(
            "SCENE ${sceneIndex + 1}",
            width / 2f,
            height * 0.41f,
            badgePaint
        )

        // Centered Devanagari-friendly caption
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = minOf(width, height) * 0.052f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(12f, 0f, 4f, Color.argb(160, 0, 0, 0))
        }
        val textWidth = (width * 0.76f).toInt().coerceAtLeast(100)
        val layout = StaticLayout.Builder
            .obtain(caption.take(120), 0, caption.take(120).length, textPaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(6f, 1.15f)
            .setMaxLines(4)
            .build()

        canvas.save()
        canvas.translate((width - textWidth) / 2f, (height - layout.height) / 2f + 18f)
        layout.draw(canvas)
        canvas.restore()

        return bitmap
    }

    private fun centerCropScale(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        if (src.width == targetW && src.height == targetH) return src
        val srcRatio = src.width.toFloat() / src.height.toFloat()
        val dstRatio = targetW.toFloat() / targetH.toFloat()

        val cropW: Int
        val cropH: Int
        val offsetX: Int
        val offsetY: Int

        if (srcRatio > dstRatio) {
            cropH = src.height
            cropW = (src.height * dstRatio).toInt().coerceAtMost(src.width)
            offsetX = (src.width - cropW) / 2
            offsetY = 0
        } else {
            cropW = src.width
            cropH = (src.width / dstRatio).toInt().coerceAtMost(src.height)
            offsetX = 0
            offsetY = (src.height - cropH) / 2
        }

        val cropped = Bitmap.createBitmap(src, offsetX, offsetY, cropW, cropH)
        val scaled = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
        if (cropped !== src && cropped !== scaled) {
            cropped.recycle()
        }
        return scaled
    }
}
