package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AspectRatioOption
import com.example.model.CreationItem
import com.example.model.GenerationUiState
import com.example.model.StudioDraftState
import com.example.model.VIDEO_STARTER_PROMPTS
import com.example.model.VideoDurationOption
import com.example.model.VisualStylePreset
import com.example.ui.components.AspectRatioSelector
import com.example.ui.components.DurationSelector
import com.example.ui.components.ErrorBanner
import com.example.ui.components.GenerationProgressCard
import com.example.ui.components.GlassCard
import com.example.ui.components.GradientGenerateButton
import com.example.ui.components.NoticeBanner
import com.example.ui.components.PromptInputSection
import com.example.ui.components.SectionHeader
import com.example.ui.components.SeedControlRow
import com.example.ui.components.StoryboardStrip
import com.example.ui.components.StudioToggleRow
import com.example.ui.components.StylePresetSelector
import com.example.ui.components.VideoPlayerCard
import com.example.ui.theme.DeepSlateBg
import com.example.ui.theme.IndigoPrimary
import com.example.ui.theme.IndigoSoft
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurfaceHigh
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VioletSecondary

@Composable
fun VideoStudioScreen(
    draft: StudioDraftState,
    state: GenerationUiState,
    isWideLayout: Boolean,
    onPromptChange: (String) -> Unit,
    onAspectRatioChange: (AspectRatioOption) -> Unit,
    onStyleChange: (VisualStylePreset) -> Unit,
    onDurationChange: (VideoDurationOption) -> Unit,
    onAutoEnhanceChange: (Boolean) -> Unit,
    onCaptionsChange: (Boolean) -> Unit,
    onRandomSeedChange: (Boolean) -> Unit,
    onCustomSeedChange: (String) -> Unit,
    onAudioPicked: (android.net.Uri?) -> Unit,
    onGenerateClick: (Boolean) -> Unit,
    onCancelClick: () -> Unit,
    onDismissError: () -> Unit,
    onSaveToGallery: (CreationItem) -> Unit,
    onShare: (CreationItem) -> Unit,
    onRegenerateScene: (CreationItem, Int) -> Unit,
    onUpdateCaption: (CreationItem, Int, String) -> Unit
) {
    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> onAudioPicked(uri) }
    )

    val controlsContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PromptInputSection(
                prompt = draft.prompt,
                placeholder = stringResource(R.string.prompt_placeholder_video),
                starterChips = VIDEO_STARTER_PROMPTS,
                onPromptChange = onPromptChange,
                testTag = "video_prompt_input"
            )

            GlassCard {
                SectionHeader(
                    title = stringResource(R.string.options_label),
                    icon = Icons.Rounded.Tune
                )
                AspectRatioSelector(
                    selected = draft.aspectRatio,
                    onSelect = onAspectRatioChange,
                    testTagPrefix = "video"
                )
                DurationSelector(
                    selected = draft.duration,
                    onSelect = onDurationChange
                )
                StylePresetSelector(
                    selected = draft.style,
                    onSelect = onStyleChange,
                    testTagPrefix = "video"
                )
                StudioToggleRow(
                    title = stringResource(R.string.toggle_auto_enhance),
                    subtitle = stringResource(R.string.toggle_auto_enhance_desc),
                    checked = draft.autoEnhance,
                    onCheckedChange = onAutoEnhanceChange,
                    testTag = "video_auto_enhance_switch"
                )
                StudioToggleRow(
                    title = stringResource(R.string.toggle_captions),
                    subtitle = stringResource(R.string.toggle_captions_desc),
                    checked = draft.showCaptions,
                    onCheckedChange = onCaptionsChange,
                    testTag = "video_captions_switch"
                )

                // Background Music Picker (MP3 / WAV)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.audio_section_label),
                        style = MaterialTheme.typography.titleSmall,
                        color = TextSecondary
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SlateSurfaceHigh,
                        border = BorderStroke(
                            1.dp,
                            if (draft.selectedAudio != null) VioletSecondary.copy(alpha = 0.55f) else SlateBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (draft.selectedAudio != null) {
                                        Icons.Rounded.AudioFile
                                    } else {
                                        Icons.Rounded.MusicNote
                                    },
                                    contentDescription = null,
                                    tint = if (draft.selectedAudio != null) VioletSecondary else TextMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = draft.selectedAudio?.displayName
                                        ?: stringResource(R.string.audio_none),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (draft.selectedAudio != null) TextPrimary else TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (draft.selectedAudio != null) {
                                IconButton(
                                    onClick = { onAudioPicked(null) },
                                    modifier = Modifier.testTag("video_audio_remove")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.audio_remove),
                                        tint = TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        audioPickerLauncher.launch(
                                            arrayOf("audio/mpeg", "audio/wav", "audio/x-wav", "audio/*")
                                        )
                                    },
                                    border = BorderStroke(1.dp, IndigoPrimary.copy(alpha = 0.6f)),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("video_audio_pick")
                                ) {
                                    Text(
                                        text = stringResource(R.string.audio_pick_button),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = IndigoSoft
                                    )
                                }
                            }
                        }
                    }
                }

                SeedControlRow(
                    randomSeed = draft.randomSeed,
                    customSeed = draft.customSeed,
                    onRandomToggle = onRandomSeedChange,
                    onCustomSeedChange = onCustomSeedChange,
                    testTagPrefix = "video"
                )
            }

            if (state is GenerationUiState.Error) {
                ErrorBanner(
                    message = state.message,
                    onRetry = if (state.canRetry) { { onGenerateClick(false) } } else null,
                    onDismiss = onDismissError
                )
            }

            GradientGenerateButton(
                text = stringResource(R.string.btn_generate_video, draft.duration.seconds),
                enabled = draft.prompt.isNotBlank(),
                isLoading = state is GenerationUiState.Working,
                onClick = { onGenerateClick(false) },
                testTag = "generate_video_button"
            )
        }
    }

    val previewContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            when (state) {
                is GenerationUiState.Working -> {
                    GenerationProgressCard(
                        state = state,
                        onCancel = onCancelClick,
                        testTag = "video_progress_card"
                    )
                }

                is GenerationUiState.Success -> {
                    val item = state.creation
                    GlassCard(borderColor = IndigoPrimary.copy(alpha = 0.5f)) {
                        SectionHeader(
                            title = "${item.durationSeconds ?: 15}s MP4 Preview",
                            icon = Icons.Rounded.MovieCreation,
                            trailing = {
                                Surface(
                                    color = IndigoPrimary.copy(alpha = 0.22f),
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Text(
                                        text = "${item.aspectRatio.label} • ${item.stylePreset.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = IndigoSoft,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        )

                        state.notice?.let { NoticeBanner(message = it, isWarning = true) }

                        VideoPlayerCard(
                            videoPath = item.mediaPath,
                            aspectRatio = item.aspectRatio.ratioFloat
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onSaveToGallery(item) },
                                colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("video_save_gallery")
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.btn_save_gallery),
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = { onShare(item) },
                                border = BorderStroke(1.dp, SlateBorder),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("video_share")
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.btn_share), modifier = Modifier.size(18.dp), tint = TextPrimary)
                            }

                            OutlinedButton(
                                onClick = { onGenerateClick(true) },
                                border = BorderStroke(1.dp, SlateBorder),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("video_regen_all")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.btn_regenerate), modifier = Modifier.size(18.dp), tint = IndigoSoft)
                            }
                        }
                    }

                    StoryboardStrip(
                        scenes = item.scenes,
                        isBusy = false,
                        onRegenerateScene = { idx -> onRegenerateScene(item, idx) },
                        onUpdateCaption = { idx, cap -> onUpdateCaption(item, idx, cap) }
                    )
                }

                else -> {
                    GlassCard(contentPadding = PaddingValues(0.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .clip(RoundedCornerShape(20.dp))
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_studio_hero_1798018255103),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                DeepSlateBg.copy(alpha = 0.25f),
                                                DeepSlateBg.copy(alpha = 0.90f)
                                            )
                                        )
                                    )
                            )
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MovieCreation,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(30.dp)
                                )
                                Text(
                                    text = stringResource(R.string.video_studio_title),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                                Text(
                                    text = stringResource(R.string.empty_preview_video),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (isWideLayout) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1.05f)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp)
            ) {
                controlsContent()
                Spacer(modifier = Modifier.height(24.dp))
            }
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp)
            ) {
                previewContent()
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            previewContent()
            controlsContent()
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}
