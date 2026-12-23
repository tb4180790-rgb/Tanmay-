package com.example.model

import android.net.Uri

enum class StudioTab {
    VIDEO,
    IMAGE,
    CREATIONS
}

enum class CreationType(val raw: String) {
    VIDEO("VIDEO"),
    IMAGE("IMAGE");

    companion object {
        fun fromRaw(raw: String): CreationType =
            entries.firstOrNull { it.raw == raw } ?: IMAGE
    }
}

enum class HistoryFilter {
    ALL,
    VIDEOS,
    IMAGES
}

enum class AspectRatioOption(
    val id: String,
    val label: String,
    val subtitle: String,
    val width: Int,
    val height: Int
) {
    PORTRAIT_9_16("9:16", "9:16", "Reels", 720, 1280),
    LANDSCAPE_16_9("16:9", "16:9", "YouTube", 1280, 720),
    SQUARE_1_1("1:1", "1:1", "Square", 720, 720);

    val ratioFloat: Float get() = width.toFloat() / height.toFloat()

    companion object {
        fun fromId(id: String): AspectRatioOption =
            entries.firstOrNull { it.id == id } ?: PORTRAIT_9_16
    }
}

enum class VisualStylePreset(
    val id: String,
    val label: String,
    val promptSuffix: String
) {
    CINEMATIC(
        id = "Cinematic",
        label = "Cinematic",
        promptSuffix = "cinematic lighting, 35mm film lens, anamorphic depth of field, rich color grading, ultra detailed, dramatic atmosphere"
    ),
    ANIMATION_3D(
        id = "3D Animation",
        label = "3D Animation",
        promptSuffix = "Pixar and DreamWorks inspired 3D animated film style, soft global illumination, expressive forms, vibrant clean render"
    ),
    ANIME(
        id = "Anime",
        label = "Anime",
        promptSuffix = "high-budget Japanese anime feature film art, Makoto Shinkai sky lighting, crisp line art, lush painterly background"
    ),
    PHOTOREALISTIC(
        id = "Photorealistic",
        label = "Photorealistic",
        promptSuffix = "photorealistic DSLR photography, natural lighting, sharp textures, authentic lens bokeh, 8k editorial quality"
    ),
    CYBERPUNK(
        id = "Cyberpunk",
        label = "Cyberpunk",
        promptSuffix = "cyberpunk neon noir, rain-slicked reflections, indigo and violet holograms, volumetric fog, futuristic architecture"
    ),
    VINTAGE_FILM(
        id = "Vintage Film",
        label = "Vintage Film",
        promptSuffix = "retro 1970s Kodachrome analog film, subtle grain, warm halation, nostalgic sunlit tones, classic composition"
    );

    companion object {
        fun fromId(id: String): VisualStylePreset =
            entries.firstOrNull { it.id == id } ?: CINEMATIC
    }
}

enum class VideoDurationOption(val seconds: Int, val label: String) {
    TEN(10, "10s"),
    FIFTEEN(15, "15s"),
    TWENTY(20, "20s")
}

enum class MotionType(val label: String) {
    ZOOM_IN("Zoom In"),
    ZOOM_OUT("Zoom Out"),
    PAN_LEFT("Pan Left"),
    PAN_RIGHT("Pan Right");

    companion object {
        fun forSceneIndex(index: Int): MotionType =
            entries[index.mod(entries.size)]

        fun fromName(name: String): MotionType =
            entries.firstOrNull { it.name == name } ?: ZOOM_IN
    }
}

data class ScenePlan(
    val index: Int,
    val title: String,
    val visualPrompt: String,
    val caption: String,
    val motionType: MotionType,
    val seed: Int,
    val bitmapPath: String? = null,
    val isFallbackFrame: Boolean = false
)

data class StoryboardResult(
    val enhancedPrompt: String,
    val scenes: List<ScenePlan>,
    val usedFallback: Boolean,
    val notice: String? = null
)

data class SelectedAudioTrack(
    val uri: Uri,
    val displayName: String
)

data class StudioDraftState(
    val prompt: String = "",
    val aspectRatio: AspectRatioOption = AspectRatioOption.PORTRAIT_9_16,
    val style: VisualStylePreset = VisualStylePreset.CINEMATIC,
    val duration: VideoDurationOption = VideoDurationOption.FIFTEEN,
    val autoEnhance: Boolean = true,
    val showCaptions: Boolean = true,
    val randomSeed: Boolean = true,
    val customSeed: String = "42891",
    val selectedAudio: SelectedAudioTrack? = null
)

data class CreationItem(
    val id: Long,
    val type: CreationType,
    val prompt: String,
    val enhancedPrompt: String,
    val stylePreset: VisualStylePreset,
    val aspectRatio: AspectRatioOption,
    val durationSeconds: Int?,
    val seed: Int,
    val mediaPath: String,
    val thumbnailPath: String,
    val hasAudio: Boolean,
    val hasCaptions: Boolean,
    val scenes: List<ScenePlan>,
    val usedFallbackStoryboard: Boolean,
    val createdAt: Long
)

sealed interface GenerationUiState {
    data object Idle : GenerationUiState
    data class Working(
        val stepLabel: String,
        val detailLabel: String = "",
        val progress: Float = 0f,
        val completedScenes: Int = 0,
        val totalScenes: Int = 4,
        val isFallbackNotice: Boolean = false
    ) : GenerationUiState

    data class Success(
        val creation: CreationItem,
        val notice: String? = null
    ) : GenerationUiState

    data class Error(
        val message: String,
        val canRetry: Boolean = true
    ) : GenerationUiState
}

data class StarterPromptChip(
    val label: String,
    val prompt: String,
    val isHindi: Boolean = false
)

val VIDEO_STARTER_PROMPTS = listOf(
    StarterPromptChip(
        label = "Mumbai Rain (Hindi)",
        prompt = "रात की बारिश में मुंबई मरीन ड्राइव की चमकती नीली रोशनी, सिनेमैटिक सफर",
        isHindi = true
    ),
    StarterPromptChip(
        label = "Neon Tokyo",
        prompt = "A serene samurai walking through a glowing neon Tokyo alley after midnight rain",
        isHindi = false
    ),
    StarterPromptChip(
        label = "Himalayan Dawn (Hindi)",
        prompt = "हिमालय की बर्फीली चोटियों पर सुनहरी सुबह, बादलों से निकलती पहली किरण",
        isHindi = true
    ),
    StarterPromptChip(
        label = "Space Voyage",
        prompt = "Astronaut drifting above a glowing violet nebula ring around an ancient icy planet",
        isHindi = false
    )
)

val IMAGE_STARTER_PROMPTS = listOf(
    StarterPromptChip(
        label = "Diwali Rooftop (Hindi)",
        prompt = "दीयों से सजी छत, रात के आसमान में रंग-बिरंगी आतिशबाजी और सुनहरी रोशनी",
        isHindi = true
    ),
    StarterPromptChip(
        label = "Floating Castle",
        prompt = "Floating crystal castle above golden clouds at sunset with soaring lanterns",
        isHindi = false
    ),
    StarterPromptChip(
        label = "Cyber Cafe",
        prompt = "Cozy rain-streaked futuristic coffee shop glowing with indigo and amber neon",
        isHindi = false
    ),
    StarterPromptChip(
        label = "Jaipur Sunset (Hindi)",
        prompt = "जयपुर के हवा महल पर गुलाबी शाम की धूप, राजसी वास्तुकला",
        isHindi = true
    )
)
