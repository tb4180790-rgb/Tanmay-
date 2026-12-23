package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.AspectRatioOption
import com.example.model.CreationItem
import com.example.model.GenerationUiState
import com.example.model.IMAGE_STARTER_PROMPTS
import com.example.model.StudioDraftState
import com.example.model.VisualStylePreset
import com.example.ui.components.AspectRatioSelector
import com.example.ui.components.ErrorBanner
import com.example.ui.components.GenerationProgressCard
import com.example.ui.components.GlassCard
import com.example.ui.components.GradientGenerateButton
import com.example.ui.components.NoticeBanner
import com.example.ui.components.PromptInputSection
import com.example.ui.components.SectionHeader
import com.example.ui.components.SeedControlRow
import com.example.ui.components.StudioToggleRow
import com.example.ui.components.StylePresetSelector
import com.example.ui.theme.DeepSlateBg
import com.example.ui.theme.IndigoPrimary
import com.example.ui.theme.IndigoSoft
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurfaceHighest
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.io.File

@Composable
fun ImageStudioScreen(
    draft: StudioDraftState,
    state: GenerationUiState,
    isWideLayout: Boolean,
    onBackToVideo: () -> Unit,
    onPromptChange: (String) -> Unit,
    onAspectRatioChange: (AspectRatioOption) -> Unit,
    onStyleChange: (VisualStylePreset) -> Unit,
    onAutoEnhanceChange: (Boolean) -> Unit,
    onRandomSeedChange: (Boolean) -> Unit,
    onCustomSeedChange: (String) -> Unit,
    onGenerateClick: (Boolean) -> Unit,
    onCancelClick: () -> Unit,
    onDismissError: () -> Unit,
    onSaveToGallery: (CreationItem) -> Unit,
    onShare: (CreationItem) -> Unit
) {
    BackHandler(onBack = onBackToVideo)

    val controlsContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PromptInputSection(
                prompt = draft.prompt,
                placeholder = stringResource(R.string.prompt_placeholder_image),
                starterChips = IMAGE_STARTER_PROMPTS,
                onPromptChange = onPromptChange,
                testTag = "image_prompt_input"
            )

            GlassCard {
                SectionHeader(
                    title = stringResource(R.string.options_label),
                    icon = Icons.Rounded.Tune
                )
                AspectRatioSelector(
                    selected = draft.aspectRatio,
                    onSelect = onAspectRatioChange,
                    testTagPrefix = "image"
                )
                StylePresetSelector(
                    selected = draft.style,
                    onSelect = onStyleChange,
                    testTagPrefix = "image"
                )
                StudioToggleRow(
                    title = stringResource(R.string.toggle_auto_enhance),
                    subtitle = "Polishes your prompt for richer Flux detail",
                    checked = draft.autoEnhance,
                    onCheckedChange = onAutoEnhanceChange,
                    testTag = "image_auto_enhance_switch"
                )
                SeedControlRow(
                    randomSeed = draft.randomSeed,
                    customSeed = draft.customSeed,
                    onRandomToggle = onRandomSeedChange,
                    onCustomSeedChange = onCustomSeedChange,
                    testTagPrefix = "image"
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
                text = stringResource(R.string.btn_generate_image),
                enabled = draft.prompt.isNotBlank(),
                isLoading = state is GenerationUiState.Working,
                onClick = { onGenerateClick(false) },
                testTag = "generate_image_button"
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
                        testTag = "image_progress_card"
                    )
                }

                is GenerationUiState.Success -> {
                    val item = state.creation
                    GlassCard(borderColor = IndigoPrimary.copy(alpha = 0.5f)) {
                        SectionHeader(
                            title = "Generated PNG",
                            icon = Icons.Rounded.AutoAwesome,
                            trailing = {
                                Surface(
                                    color = IndigoPrimary.copy(alpha = 0.22f),
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Text(
                                        text = "${item.aspectRatio.label} • Seed ${item.seed}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = IndigoSoft,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        )

                        state.notice?.let { NoticeBanner(message = it, isWarning = true) }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(item.aspectRatio.ratioFloat.coerceIn(0.65f, 1.85f))
                                .clip(RoundedCornerShape(16.dp))
                                .background(SlateSurfaceHighest),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(
                                model = File(item.mediaPath),
                                contentDescription = stringResource(R.string.cd_generated_image),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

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
                                    .testTag("image_save_gallery")
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.btn_save_gallery), maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onShare(item) },
                                border = BorderStroke(1.dp, SlateBorder),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("image_share")
                            ) {
                                Icon(
                                    Icons.Rounded.Share,
                                    contentDescription = stringResource(R.string.btn_share),
                                    modifier = Modifier.size(18.dp),
                                    tint = TextPrimary
                                )
                            }
                            OutlinedButton(
                                onClick = { onGenerateClick(true) },
                                border = BorderStroke(1.dp, SlateBorder),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("image_regen_seed")
                            ) {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = stringResource(R.string.btn_regenerate),
                                    modifier = Modifier.size(18.dp),
                                    tint = IndigoSoft
                                )
                            }
                        }
                    }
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
                                    imageVector = Icons.Rounded.Image,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(30.dp)
                                )
                                Text(
                                    text = stringResource(R.string.image_studio_title),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                                Text(
                                    text = stringResource(R.string.empty_preview_image),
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
