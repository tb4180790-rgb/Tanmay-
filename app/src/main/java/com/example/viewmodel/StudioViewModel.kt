package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CreationsRepository
import com.example.data.PollinationsService
import com.example.data.StoryboardService
import com.example.data.VideoRenderEngine
import com.example.data.isInternetAvailable
import com.example.data.local.AppDatabase
import com.example.model.AspectRatioOption
import com.example.model.CreationItem
import com.example.model.CreationType
import com.example.model.GenerationUiState
import com.example.model.HistoryFilter
import com.example.model.ScenePlan
import com.example.model.SelectedAudioTrack
import com.example.model.StudioDraftState
import com.example.model.StudioTab
import com.example.model.VideoDurationOption
import com.example.model.VisualStylePreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private const val TAG = "StudioViewModel"

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val networkCheck: () -> Boolean = { isInternetAvailable(appContext) }
    private val storyboardService = StoryboardService(isNetworkAvailable = networkCheck)
    private val pollinationsService = PollinationsService(isNetworkAvailable = networkCheck)
    private val videoRenderEngine = VideoRenderEngine(appContext)
    private val repository = CreationsRepository(
        context = appContext,
        dao = AppDatabase.getInstance(appContext).creationDao()
    )

    private val _activeTab = MutableStateFlow(StudioTab.VIDEO)
    val activeTab: StateFlow<StudioTab> = _activeTab.asStateFlow()

    private val _videoDraft = MutableStateFlow(StudioDraftState())
    val videoDraft: StateFlow<StudioDraftState> = _videoDraft.asStateFlow()

    private val _imageDraft = MutableStateFlow(
        StudioDraftState(aspectRatio = AspectRatioOption.SQUARE_1_1)
    )
    val imageDraft: StateFlow<StudioDraftState> = _imageDraft.asStateFlow()

    private val _videoState = MutableStateFlow<GenerationUiState>(GenerationUiState.Idle)
    val videoState: StateFlow<GenerationUiState> = _videoState.asStateFlow()

    private val _imageState = MutableStateFlow<GenerationUiState>(GenerationUiState.Idle)
    val imageState: StateFlow<GenerationUiState> = _imageState.asStateFlow()

    private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
    val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    val allCreations: StateFlow<List<CreationItem>> = repository.observeCreations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredCreations: StateFlow<List<CreationItem>> = combine(
        allCreations,
        _historyFilter
    ) { items, filter ->
        when (filter) {
            HistoryFilter.ALL -> items
            HistoryFilter.VIDEOS -> items.filter { it.type == CreationType.VIDEO }
            HistoryFilter.IMAGES -> items.filter { it.type == CreationType.IMAGE }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var videoJob: Job? = null
    private var imageJob: Job? = null

    fun selectTab(tab: StudioTab) {
        _activeTab.value = tab
    }

    fun setHistoryFilter(filter: HistoryFilter) {
        _historyFilter.value = filter
    }

    // ---- Video Draft Updates ----
    fun updateVideoPrompt(value: String) = _videoDraft.update { it.copy(prompt = value) }
    fun updateVideoAspectRatio(value: AspectRatioOption) = _videoDraft.update { it.copy(aspectRatio = value) }
    fun updateVideoStyle(value: VisualStylePreset) = _videoDraft.update { it.copy(style = value) }
    fun updateVideoDuration(value: VideoDurationOption) = _videoDraft.update { it.copy(duration = value) }
    fun updateVideoAutoEnhance(value: Boolean) = _videoDraft.update { it.copy(autoEnhance = value) }
    fun updateVideoCaptions(value: Boolean) = _videoDraft.update { it.copy(showCaptions = value) }
    fun updateVideoRandomSeed(value: Boolean) = _videoDraft.update { it.copy(randomSeed = value) }
    fun updateVideoCustomSeed(value: String) {
        val digitsOnly = value.filter { it.isDigit() }.take(7)
        _videoDraft.update { it.copy(customSeed = digitsOnly) }
    }

    fun setVideoAudioUri(uri: Uri?) {
        if (uri == null) {
            _videoDraft.update { it.copy(selectedAudio = null) }
            return
        }
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val displayName = resolveDisplayName(uri) ?: "Background audio"
        _videoDraft.update {
            it.copy(selectedAudio = SelectedAudioTrack(uri = uri, displayName = displayName))
        }
        emitSnackbar("Audio attached: $displayName")
    }

    // ---- Image Draft Updates ----
    fun updateImagePrompt(value: String) = _imageDraft.update { it.copy(prompt = value) }
    fun updateImageAspectRatio(value: AspectRatioOption) = _imageDraft.update { it.copy(aspectRatio = value) }
    fun updateImageStyle(value: VisualStylePreset) = _imageDraft.update { it.copy(style = value) }
    fun updateImageAutoEnhance(value: Boolean) = _imageDraft.update { it.copy(autoEnhance = value) }
    fun updateImageRandomSeed(value: Boolean) = _imageDraft.update { it.copy(randomSeed = value) }
    fun updateImageCustomSeed(value: String) {
        val digitsOnly = value.filter { it.isDigit() }.take(7)
        _imageDraft.update { it.copy(customSeed = digitsOnly) }
    }

    fun cancelVideoGeneration() {
        videoJob?.cancel()
        videoJob = null
        _videoState.value = GenerationUiState.Idle
        emitSnackbar("Video generation cancelled")
    }

    fun cancelImageGeneration() {
        imageJob?.cancel()
        imageJob = null
        _imageState.value = GenerationUiState.Idle
        emitSnackbar("Image generation cancelled")
    }

    fun clearVideoError() {
        if (_videoState.value is GenerationUiState.Error) {
            _videoState.value = GenerationUiState.Idle
        }
    }

    fun clearImageError() {
        if (_imageState.value is GenerationUiState.Error) {
            _imageState.value = GenerationUiState.Idle
        }
    }

    fun generateVideo(forceRandomSeed: Boolean = false) {
        val draft = _videoDraft.value
        val cleanPrompt = draft.prompt.trim()
        if (cleanPrompt.isEmpty()) {
            _videoState.value = GenerationUiState.Error(
                message = "Please enter a prompt in Hindi or English first.",
                canRetry = false
            )
            return
        }

        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            val allocatedBitmaps = mutableListOf<Bitmap>()
            try {
                val baseSeed = resolveSeed(draft, forceRandomSeed)
                _videoState.value = GenerationUiState.Working(
                    stepLabel = if (draft.autoEnhance) "Writing 4-scene script..." else "Preparing 4-scene storyboard...",
                    detailLabel = "Hindi & English storyboarding",
                    progress = 0.05f,
                    completedScenes = 0,
                    totalScenes = 4
                )

                val storyboard = storyboardService.buildStoryboard(
                    userPrompt = cleanPrompt,
                    style = draft.style,
                    autoEnhance = draft.autoEnhance,
                    baseSeed = baseSeed
                )

                val scenesWithFiles = mutableListOf<ScenePlan>()
                val totalScenes = storyboard.scenes.size
                var fallbackFrameCount = 0

                for ((index, scene) in storyboard.scenes.withIndex()) {
                    val baseProgress = 0.14f + (index.toFloat() / totalScenes.toFloat()) * 0.52f
                    _videoState.value = GenerationUiState.Working(
                        stepLabel = "Generating Scene ${index + 1}/$totalScenes...",
                        detailLabel = scene.title,
                        progress = baseProgress,
                        completedScenes = index,
                        totalScenes = totalScenes,
                        isFallbackNotice = storyboard.usedFallback && storyboard.notice != null
                    )

                    val imgResult = pollinationsService.fetchImage(
                        prompt = scene.visualPrompt,
                        captionForFallback = scene.caption,
                        aspectRatio = draft.aspectRatio,
                        initialSeed = scene.seed,
                        sceneNumber = index + 1,
                        onRetry = { attempt, maxAttempts ->
                            _videoState.value = GenerationUiState.Working(
                                stepLabel = "Generating Scene ${index + 1}/$totalScenes (Retry $attempt/$maxAttempts)...",
                                detailLabel = "Trying a fresh seed for sharper art",
                                progress = baseProgress + 0.03f,
                                completedScenes = index,
                                totalScenes = totalScenes
                            )
                        }
                    )

                    if (imgResult.isFallbackFrame) fallbackFrameCount++
                    allocatedBitmaps.add(imgResult.bitmap)

                    val sceneFile = repository.newMediaFile("scene_${index + 1}", "png")
                    withContext(Dispatchers.IO) {
                        pollinationsService.saveBitmapAsPng(imgResult.bitmap, sceneFile)
                    }

                    scenesWithFiles.add(
                        scene.copy(
                            seed = imgResult.usedSeed,
                            bitmapPath = sceneFile.absolutePath,
                            isFallbackFrame = imgResult.isFallbackFrame
                        )
                    )
                }

                // Render MP4 video
                val durationSec = draft.duration.seconds
                val mp4File = repository.newMediaFile("freevid", "mp4")
                val renderResult = videoRenderEngine.renderVideo(
                    scenes = scenesWithFiles,
                    bitmaps = allocatedBitmaps,
                    aspectRatio = draft.aspectRatio,
                    durationSeconds = durationSec,
                    showCaptions = draft.showCaptions,
                    audioUri = draft.selectedAudio?.uri,
                    outputFile = mp4File,
                    onProgress = { ratio ->
                        val pct = (ratio * 100f).roundToInt().coerceIn(0, 100)
                        _videoState.value = GenerationUiState.Working(
                            stepLabel = "Rendering ${durationSec}s Video... $pct%",
                            detailLabel = if (draft.selectedAudio != null) {
                                "Mixing Ken Burns, crossfades & audio"
                            } else {
                                "Encoding H.264 MP4 at 30 FPS"
                            },
                            progress = 0.68f + ratio * 0.30f,
                            completedScenes = totalScenes,
                            totalScenes = totalScenes
                        )
                    }
                )

                val thumbPath = scenesWithFiles.firstOrNull()?.bitmapPath ?: mp4File.absolutePath
                val created = repository.insertCreation(
                    CreationItem(
                        id = 0,
                        type = CreationType.VIDEO,
                        prompt = cleanPrompt,
                        enhancedPrompt = storyboard.enhancedPrompt,
                        stylePreset = draft.style,
                        aspectRatio = draft.aspectRatio,
                        durationSeconds = durationSec,
                        seed = baseSeed,
                        mediaPath = renderResult.outputFile.absolutePath,
                        thumbnailPath = thumbPath,
                        hasAudio = renderResult.hasAudio,
                        hasCaptions = draft.showCaptions,
                        scenes = scenesWithFiles,
                        usedFallbackStoryboard = storyboard.usedFallback,
                        createdAt = System.currentTimeMillis()
                    )
                )

                val notices = buildList {
                    storyboard.notice?.let { add(it) }
                    if (fallbackFrameCount > 0) {
                        add("$fallbackFrameCount scene(s) used stylized fallback frames")
                    }
                    renderResult.audioWarning?.let { add(it) }
                }
                val combinedNotice = notices.joinToString(" • ").takeIf { it.isNotBlank() }

                _videoState.value = GenerationUiState.Success(
                    creation = created,
                    notice = combinedNotice
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Video generation failed", e)
                _videoState.value = GenerationUiState.Error(
                    message = e.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Could not finish rendering the video. Please try again."
                )
            } finally {
                allocatedBitmaps.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
            }
        }
    }

    fun regenerateSingleScene(creation: CreationItem, sceneIndex: Int) {
        if (creation.type != CreationType.VIDEO || sceneIndex !in creation.scenes.indices) return
        val draft = _videoDraft.value
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            val loadedBitmaps = mutableListOf<Bitmap>()
            try {
                val targetScene = creation.scenes[sceneIndex]
                val freshSeed = StoryboardService.randomSeed()

                _videoState.value = GenerationUiState.Working(
                    stepLabel = "Regenerating Scene ${sceneIndex + 1}/4...",
                    detailLabel = "Fetching new variation with seed $freshSeed",
                    progress = 0.25f,
                    completedScenes = sceneIndex,
                    totalScenes = creation.scenes.size
                )

                val newResult = pollinationsService.fetchImage(
                    prompt = targetScene.visualPrompt,
                    captionForFallback = targetScene.caption,
                    aspectRatio = creation.aspectRatio,
                    initialSeed = freshSeed,
                    sceneNumber = sceneIndex + 1,
                    onRetry = { attempt, maxAttempts ->
                        _videoState.value = GenerationUiState.Working(
                            stepLabel = "Regenerating Scene ${sceneIndex + 1}/4 (Retry $attempt/$maxAttempts)...",
                            detailLabel = "Switching seed",
                            progress = 0.35f,
                            completedScenes = sceneIndex,
                            totalScenes = creation.scenes.size
                        )
                    }
                )

                val newSceneFile = repository.newMediaFile("scene_${sceneIndex + 1}", "png")
                withContext(Dispatchers.IO) {
                    pollinationsService.saveBitmapAsPng(newResult.bitmap, newSceneFile)
                }

                val updatedScenes = creation.scenes.mapIndexed { idx, scene ->
                    if (idx == sceneIndex) {
                        scene.copy(
                            seed = newResult.usedSeed,
                            bitmapPath = newSceneFile.absolutePath,
                            isFallbackFrame = newResult.isFallbackFrame
                        )
                    } else scene
                }

                // Load all 4 bitmaps for re-encoding
                for ((idx, scene) in updatedScenes.withIndex()) {
                    val bmp = if (idx == sceneIndex) {
                        newResult.bitmap
                    } else {
                        loadSceneBitmapOrFallback(scene, creation.aspectRatio)
                    }
                    loadedBitmaps.add(bmp)
                }

                val durationSec = creation.durationSeconds ?: 15
                val newMp4File = repository.newMediaFile("freevid", "mp4")
                val renderResult = videoRenderEngine.renderVideo(
                    scenes = updatedScenes,
                    bitmaps = loadedBitmaps,
                    aspectRatio = creation.aspectRatio,
                    durationSeconds = durationSec,
                    showCaptions = creation.hasCaptions,
                    audioUri = if (creation.hasAudio) draft.selectedAudio?.uri else null,
                    outputFile = newMp4File,
                    onProgress = { ratio ->
                        val pct = (ratio * 100f).roundToInt().coerceIn(0, 100)
                        _videoState.value = GenerationUiState.Working(
                            stepLabel = "Re-rendering ${durationSec}s Video... $pct%",
                            detailLabel = "Applying updated Scene ${sceneIndex + 1}",
                            progress = 0.50f + ratio * 0.49f,
                            completedScenes = updatedScenes.size,
                            totalScenes = updatedScenes.size
                        )
                    }
                )

                val oldMedia = File(creation.mediaPath)
                val oldSceneFile = targetScene.bitmapPath?.let { File(it) }

                val updatedCreation = creation.copy(
                    mediaPath = renderResult.outputFile.absolutePath,
                    thumbnailPath = updatedScenes.firstOrNull()?.bitmapPath ?: renderResult.outputFile.absolutePath,
                    hasAudio = renderResult.hasAudio,
                    scenes = updatedScenes
                )
                repository.updateCreation(updatedCreation)

                withContext(Dispatchers.IO) {
                    if (oldMedia.exists() && oldMedia.absolutePath != newMp4File.absolutePath) oldMedia.delete()
                    if (oldSceneFile != null && oldSceneFile.exists() && oldSceneFile.absolutePath != newSceneFile.absolutePath) {
                        oldSceneFile.delete()
                    }
                }

                val notice = if (newResult.isFallbackFrame) {
                    "Scene ${sceneIndex + 1} used a fallback gradient frame"
                } else null
                _videoState.value = GenerationUiState.Success(updatedCreation, notice)
                emitSnackbar("Scene ${sceneIndex + 1} updated!")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Scene regeneration failed", e)
                _videoState.value = GenerationUiState.Error(
                    e.localizedMessage ?: "Failed to regenerate scene."
                )
            } finally {
                loadedBitmaps.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
            }
        }
    }

    fun updateSceneCaption(creation: CreationItem, sceneIndex: Int, newCaption: String) {
        if (creation.type != CreationType.VIDEO || sceneIndex !in creation.scenes.indices) return
        val draft = _videoDraft.value
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            val loadedBitmaps = mutableListOf<Bitmap>()
            try {
                val updatedScenes = creation.scenes.mapIndexed { idx, scene ->
                    if (idx == sceneIndex) scene.copy(caption = newCaption.trim()) else scene
                }
                for (scene in updatedScenes) {
                    loadedBitmaps.add(loadSceneBitmapOrFallback(scene, creation.aspectRatio))
                }

                val durationSec = creation.durationSeconds ?: 15
                val newMp4File = repository.newMediaFile("freevid", "mp4")
                val renderResult = videoRenderEngine.renderVideo(
                    scenes = updatedScenes,
                    bitmaps = loadedBitmaps,
                    aspectRatio = creation.aspectRatio,
                    durationSeconds = durationSec,
                    showCaptions = true,
                    audioUri = if (creation.hasAudio) draft.selectedAudio?.uri else null,
                    outputFile = newMp4File,
                    onProgress = { ratio ->
                        val pct = (ratio * 100f).roundToInt().coerceIn(0, 100)
                        _videoState.value = GenerationUiState.Working(
                            stepLabel = "Updating captions... $pct%",
                            detailLabel = "Re-encoding ${durationSec}s MP4",
                            progress = ratio
                        )
                    }
                )

                val oldMedia = File(creation.mediaPath)
                val updatedCreation = creation.copy(
                    mediaPath = renderResult.outputFile.absolutePath,
                    hasCaptions = true,
                    hasAudio = renderResult.hasAudio,
                    scenes = updatedScenes
                )
                repository.updateCreation(updatedCreation)
                withContext(Dispatchers.IO) {
                    if (oldMedia.exists() && oldMedia.absolutePath != newMp4File.absolutePath) oldMedia.delete()
                }
                _videoState.value = GenerationUiState.Success(updatedCreation)
                emitSnackbar("Scene ${sceneIndex + 1} caption updated!")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Caption update failed", e)
                _videoState.value = GenerationUiState.Error(
                    e.localizedMessage ?: "Could not update caption."
                )
            } finally {
                loadedBitmaps.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
            }
        }
    }

    fun generateImage(forceRandomSeed: Boolean = false) {
        val draft = _imageDraft.value
        val cleanPrompt = draft.prompt.trim()
        if (cleanPrompt.isEmpty()) {
            _imageState.value = GenerationUiState.Error(
                message = "Please enter a prompt in Hindi or English first.",
                canRetry = false
            )
            return
        }

        imageJob?.cancel()
        imageJob = viewModelScope.launch {
            var generatedBitmap: Bitmap? = null
            try {
                val seed = resolveSeed(draft, forceRandomSeed)
                _imageState.value = GenerationUiState.Working(
                    stepLabel = if (draft.autoEnhance) "Enhancing prompt..." else "Preparing prompt...",
                    detailLabel = "${draft.style.label} • ${draft.aspectRatio.label}",
                    progress = 0.2f,
                    completedScenes = 0,
                    totalScenes = 1
                )

                val (enhanced, enhanceNotice) = storyboardService.enhanceSingleImagePrompt(
                    userPrompt = cleanPrompt,
                    style = draft.style,
                    autoEnhance = draft.autoEnhance
                )
                val fullPrompt = "$enhanced, ${draft.style.promptSuffix}"

                _imageState.value = GenerationUiState.Working(
                    stepLabel = "Generating AI artwork...",
                    detailLabel = "Free Pollinations Flux engine",
                    progress = 0.55f,
                    completedScenes = 0,
                    totalScenes = 1,
                    isFallbackNotice = enhanceNotice != null
                )

                val result = pollinationsService.fetchImage(
                    prompt = fullPrompt,
                    captionForFallback = cleanPrompt,
                    aspectRatio = draft.aspectRatio,
                    initialSeed = seed,
                    sceneNumber = 1,
                    onRetry = { attempt, maxAttempts ->
                        _imageState.value = GenerationUiState.Working(
                            stepLabel = "Retrying image ($attempt/$maxAttempts)...",
                            detailLabel = "Trying a fresh seed",
                            progress = 0.72f,
                            completedScenes = 0,
                            totalScenes = 1
                        )
                    }
                )
                generatedBitmap = result.bitmap

                val pngFile = repository.newMediaFile("freeimg", "png")
                withContext(Dispatchers.IO) {
                    pollinationsService.saveBitmapAsPng(result.bitmap, pngFile)
                }

                val saved = repository.insertCreation(
                    CreationItem(
                        id = 0,
                        type = CreationType.IMAGE,
                        prompt = cleanPrompt,
                        enhancedPrompt = enhanced,
                        stylePreset = draft.style,
                        aspectRatio = draft.aspectRatio,
                        durationSeconds = null,
                        seed = result.usedSeed,
                        mediaPath = pngFile.absolutePath,
                        thumbnailPath = pngFile.absolutePath,
                        hasAudio = false,
                        hasCaptions = false,
                        scenes = emptyList(),
                        usedFallbackStoryboard = enhanceNotice != null,
                        createdAt = System.currentTimeMillis()
                    )
                )

                val combinedNotice = buildList {
                    enhanceNotice?.let { add(it) }
                    if (result.isFallbackFrame) add("Used stylized fallback frame (service busy)")
                }.joinToString(" • ").takeIf { it.isNotBlank() }

                _imageState.value = GenerationUiState.Success(saved, combinedNotice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                _imageState.value = GenerationUiState.Error(
                    e.localizedMessage ?: "Failed to generate image. Please try again."
                )
            } finally {
                generatedBitmap?.let { runCatching { if (!it.isRecycled) it.recycle() } }
            }
        }
    }

    fun saveCreationToGallery(item: CreationItem) {
        viewModelScope.launch {
            val result = repository.saveToGallery(item)
            emitSnackbar(result.message)
        }
    }

    fun showMessage(message: String) {
        emitSnackbar(message)
    }

    fun buildShareIntent(item: CreationItem): Intent? = repository.buildShareIntent(item)

    fun deleteCreation(item: CreationItem) {
        viewModelScope.launch {
            repository.deleteCreation(item)
            val vSuccess = _videoState.value as? GenerationUiState.Success
            if (vSuccess?.creation?.id == item.id) {
                _videoState.value = GenerationUiState.Idle
            }
            val iSuccess = _imageState.value as? GenerationUiState.Success
            if (iSuccess?.creation?.id == item.id) {
                _imageState.value = GenerationUiState.Idle
            }
            emitSnackbar("Creation deleted")
        }
    }

    fun reusePromptFromCreation(item: CreationItem) {
        if (item.type == CreationType.VIDEO) {
            _videoDraft.update {
                it.copy(
                    prompt = item.prompt,
                    aspectRatio = item.aspectRatio,
                    style = item.stylePreset,
                    duration = VideoDurationOption.entries.firstOrNull { d -> d.seconds == item.durationSeconds }
                        ?: VideoDurationOption.FIFTEEN
                )
            }
            _videoState.value = GenerationUiState.Success(item)
            _activeTab.value = StudioTab.VIDEO
        } else {
            _imageDraft.update {
                it.copy(
                    prompt = item.prompt,
                    aspectRatio = item.aspectRatio,
                    style = item.stylePreset
                )
            }
            _imageState.value = GenerationUiState.Success(item)
            _activeTab.value = StudioTab.IMAGE
        }
        emitSnackbar("Prompt loaded into studio")
    }

    private suspend fun loadSceneBitmapOrFallback(
        scene: ScenePlan,
        aspectRatio: AspectRatioOption
    ): Bitmap = withContext(Dispatchers.IO) {
        val path = scene.bitmapPath
        if (!path.isNullOrBlank()) {
            val file = File(path)
            if (file.exists()) {
                val decoded = BitmapFactory.decodeFile(file.absolutePath)
                if (decoded != null) return@withContext decoded
            }
        }
        pollinationsService.generateFallbackFrame(
            width = aspectRatio.width,
            height = aspectRatio.height,
            caption = scene.caption,
            sceneIndex = scene.index
        )
    }

    private fun resolveSeed(draft: StudioDraftState, forceRandom: Boolean): Int {
        if (forceRandom || draft.randomSeed) {
            return StoryboardService.randomSeed()
        }
        return draft.customSeed.toIntOrNull()?.coerceIn(1, 9_999_999)
            ?: StoryboardService.randomSeed()
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    private fun emitSnackbar(message: String) {
        _snackbarEvents.tryEmit(message)
    }

    override fun onCleared() {
        videoJob?.cancel()
        imageJob?.cancel()
        super.onCleared()
    }
}
