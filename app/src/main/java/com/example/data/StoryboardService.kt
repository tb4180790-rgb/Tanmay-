package com.example.data

import android.util.Log
import com.example.model.MotionType
import com.example.model.ScenePlan
import com.example.model.StoryboardResult
import com.example.model.VisualStylePreset
import com.google.firebase.ai.FirebaseAI
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.google.firebase.Firebase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.random.Random

private const val TAG = "StoryboardService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

private val DEVANAGARI_REGEX = Regex("[\\u0900-\\u097F]")

/**
 * Expands Hindi or English user prompts into a 4-scene cinematic storyboard using
 * Firebase AI Logic (gemini-4-hydrogen with gemini-3.5-flash-lite failover) and
 * gracefully falls back to a built-in bilingual scene splitter whenever AI is disabled,
 * offline, rate-limited, or unavailable.
 */
class StoryboardService(
    private val isNetworkAvailable: () -> Boolean = { true }
) {

    private val storyboardSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "enhancedPrompt" to Schema.string(
                    description = "Improved single-paragraph cinematic English prompt capturing the user's vision"
                ),
                "scenes" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "title" to Schema.string(description = "Short 2-3 word scene title"),
                            "visualPrompt" to Schema.string(
                                description = "Detailed English visual prompt for AI image generation, describing subject, camera angle, lighting, and atmosphere"
                            ),
                            "caption" to Schema.string(
                                description = "Short emotional subtitle (max 12 words) in the SAME language as the user input (Hindi if user wrote Hindi, English otherwise)"
                            )
                        )
                    ),
                    description = "Exactly 4 distinct sequential cinematic scenes telling a complete mini-story"
                )
            )
        )
    }

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = storyboardSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) {
                return false
            }
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary Gemini model timed out; failing over to flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary Gemini model hit transient failure; failing over to flash-lite", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun buildStoryboard(
        userPrompt: String,
        style: VisualStylePreset,
        autoEnhance: Boolean,
        baseSeed: Int
    ): StoryboardResult {
        val cleanPrompt = userPrompt.trim()
        if (!autoEnhance) {
            return buildLocalFallback(
                userPrompt = cleanPrompt,
                style = style,
                baseSeed = baseSeed,
                notice = null
            )
        }

        if (!isNetworkAvailable()) {
            return buildLocalFallback(
                userPrompt = cleanPrompt,
                style = style,
                baseSeed = baseSeed,
                notice = "Offline mode — used built-in smart 4-scene splitter"
            )
        }

        val isHindi = containsHindi(cleanPrompt)
        val instruction = buildString {
            appendLine("You are an expert cinematic short-video director.")
            appendLine("Turn the user's idea into a cohesive 4-scene visual storyboard (opening wide shot, rising detail, dramatic centerpiece, memorable closing frame).")
            appendLine("Visual style preset: ${style.label} (${style.promptSuffix}).")
            appendLine("Rules:")
            appendLine("1. Every visualPrompt MUST be written in vivid English for best AI image generation.")
            appendLine("2. Every caption MUST be short (6-11 words) and written in ${if (isHindi) "natural Hindi (Devanagari script)" else "English"}.")
            appendLine("3. Keep characters, setting, and lighting consistent across all 4 scenes.")
            appendLine("4. Produce exactly 4 scenes.")
            appendLine("User prompt: \"$cleanPrompt\"")
        }

        return try {
            val jsonText = runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(instruction).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }

            parseStoryboardJson(
                rawJson = jsonText,
                originalPrompt = cleanPrompt,
                style = style,
                baseSeed = baseSeed
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Firebase AI storyboard timed out; using local splitter", e)
            buildLocalFallback(
                userPrompt = cleanPrompt,
                style = style,
                baseSeed = baseSeed,
                notice = "AI storyboard timed out — used smart local scene splitter"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI storyboard unavailable; using local splitter", e)
            buildLocalFallback(
                userPrompt = cleanPrompt,
                style = style,
                baseSeed = baseSeed,
                notice = "Used built-in smart scene splitter (AI temporarily unavailable)"
            )
        }
    }

    private val primaryEnhanceModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                maxOutputTokens = 512
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackEnhanceModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                maxOutputTokens = 512
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private suspend fun <T> runWithFallbackModels(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary enhance model timed out; failing over to flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary enhance model hit transient failure; failing over to flash-lite", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun enhanceSingleImagePrompt(
        userPrompt: String,
        style: VisualStylePreset,
        autoEnhance: Boolean
    ): Pair<String, String?> {
        val cleanPrompt = userPrompt.trim()
        if (!autoEnhance) {
            return cleanPrompt to null
        }
        if (!isNetworkAvailable()) {
            return cleanPrompt to "Offline mode — used original prompt"
        }

        val prompt = buildString {
            appendLine("Expand this image idea into ONE concise, vivid English visual prompt (max 45 words) optimized for Flux image generation.")
            appendLine("Style: ${style.label} (${style.promptSuffix}).")
            appendLine("Return only the visual prompt text without quotes, labels, or markdown.")
            appendLine("User idea: \"$cleanPrompt\"")
        }

        return try {
            val enhanced = runWithFallbackModels(
                primary = primaryEnhanceModel,
                fallback = fallbackEnhanceModel
            ) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString().trim()
            }
            if (enhanced.isNotBlank()) {
                enhanced to null
            } else {
                cleanPrompt to "Used original prompt (AI returned empty text)"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Image prompt enhancement fell back to original", e)
            val reason = if (e is QuotaExceededException || e.message.orEmpty().contains("quota", ignoreCase = true) || e.message.orEmpty().contains("429")) {
                "AI quota reached — used original prompt"
            } else {
                "Used original prompt (AI unavailable)"
            }
            cleanPrompt to reason
        }
    }

    private fun parseStoryboardJson(
        rawJson: String,
        originalPrompt: String,
        style: VisualStylePreset,
        baseSeed: Int
    ): StoryboardResult {
        if (rawJson.isBlank()) {
            return buildLocalFallback(
                originalPrompt,
                style,
                baseSeed,
                "Used built-in smart scene splitter (empty AI response)"
            )
        }

        val json = JSONObject(rawJson)
        val enhancedPrompt = json.optString("enhancedPrompt", originalPrompt).ifBlank { originalPrompt }
        val scenesArray = json.optJSONArray("scenes")
        if (scenesArray == null || scenesArray.length() == 0) {
            return buildLocalFallback(
                originalPrompt,
                style,
                baseSeed,
                "Used built-in smart scene splitter"
            )
        }

        val parsedScenes = mutableListOf<ScenePlan>()
        val targetCount = minOf(4, scenesArray.length())
        for (i in 0 until targetCount) {
            val obj = scenesArray.optJSONObject(i) ?: continue
            val visual = obj.optString("visualPrompt", originalPrompt).ifBlank { originalPrompt }
            val caption = obj.optString("caption", originalPrompt).ifBlank { originalPrompt }
            val title = obj.optString("title", "Scene ${i + 1}").ifBlank { "Scene ${i + 1}" }
            parsedScenes.add(
                ScenePlan(
                    index = i,
                    title = title,
                    visualPrompt = "$visual, ${style.promptSuffix}",
                    caption = caption,
                    motionType = MotionType.forSceneIndex(i),
                    seed = deriveSceneSeed(baseSeed, i)
                )
            )
        }

        // Pad to exactly 4 scenes if model returned fewer
        if (parsedScenes.size < 4) {
            val fallback = buildLocalFallback(originalPrompt, style, baseSeed, null).scenes
            while (parsedScenes.size < 4) {
                val idx = parsedScenes.size
                parsedScenes.add(fallback[idx].copy(index = idx))
            }
        }

        return StoryboardResult(
            enhancedPrompt = enhancedPrompt,
            scenes = parsedScenes,
            usedFallback = false,
            notice = null
        )
    }

    private fun buildLocalFallback(
        userPrompt: String,
        style: VisualStylePreset,
        baseSeed: Int,
        notice: String?
    ): StoryboardResult {
        val isHindi = containsHindi(userPrompt)
        val parts = userPrompt
            .split(Regex("[,.;।!?\\n]+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val coreTopic = parts.firstOrNull() ?: userPrompt

        val shotFramings = listOf(
            "Opening Shot" to "wide establishing aerial cinematic shot, dramatic sky, expansive atmosphere",
            "Closer Look" to "medium dynamic tracking shot, rich environmental details, dramatic rim lighting",
            "Hero Moment" to "dramatic low-angle close-up masterpiece shot, glowing highlights, shallow depth of field",
            "Closing Frame" to "poetic golden dusk pull-back silhouette shot, lingering atmosphere, cinematic finale"
        )

        val hindiCaptions = listOf(
            "एक नई कहानी की शुरुआत… $coreTopic",
            parts.getOrNull(1) ?: "हर मोड़ पर दिखती खास चमक और गहराई",
            parts.getOrNull(2) ?: "सबसे यादगार पल, रोशनी और जादू के साथ",
            parts.getOrNull(3) ?: "खामोशी में गूँजती एक खूबसूरत झलक"
        )

        val englishCaptions = listOf(
            "Opening scene: ${coreTopic.take(48)}",
            parts.getOrNull(1)?.take(52) ?: "Every detail comes alive in glowing motion",
            parts.getOrNull(2)?.take(52) ?: "The centerpiece unfolds with cinematic depth",
            parts.getOrNull(3)?.take(52) ?: "A lasting closing frame in fading light"
        )

        val scenes = (0 until 4).map { idx ->
            val part = parts.getOrNull(idx % maxOf(1, parts.size)) ?: coreTopic
            val (title, framing) = shotFramings[idx]
            val caption = if (isHindi) hindiCaptions[idx] else englishCaptions[idx]
            ScenePlan(
                index = idx,
                title = title,
                visualPrompt = "$part, $framing, ${style.promptSuffix}",
                caption = caption,
                motionType = MotionType.forSceneIndex(idx),
                seed = deriveSceneSeed(baseSeed, idx)
            )
        }

        return StoryboardResult(
            enhancedPrompt = "$userPrompt, ${style.promptSuffix}",
            scenes = scenes,
            usedFallback = true,
            notice = notice
        )
    }

    private fun deriveSceneSeed(baseSeed: Int, index: Int): Int {
        return kotlin.math.abs((baseSeed + index * 7919) % 999_999).coerceAtLeast(1)
    }

    companion object {
        fun containsHindi(text: String): Boolean = DEVANAGARI_REGEX.containsMatchIn(text)

        fun randomSeed(): Int = Random.nextInt(1_000, 999_999)
    }
}
