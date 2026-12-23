package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.model.CreationItem
import com.example.model.StudioTab
import com.example.ui.screens.CreationsScreen
import com.example.ui.screens.ImageStudioScreen
import com.example.ui.screens.VideoStudioScreen
import com.example.ui.theme.DeepSlateBg
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoPrimary
import com.example.ui.theme.IndigoSoft
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceHigh
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VioletSecondary
import com.example.viewmodel.StudioViewModel

@Composable
fun FreeVidApp(
    viewModel: StudioViewModel = viewModel()
) {
    val context = LocalContext.current
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val videoDraft by viewModel.videoDraft.collectAsStateWithLifecycle()
    val imageDraft by viewModel.imageDraft.collectAsStateWithLifecycle()
    val videoState by viewModel.videoState.collectAsStateWithLifecycle()
    val imageState by viewModel.imageState.collectAsStateWithLifecycle()
    val historyFilter by viewModel.historyFilter.collectAsStateWithLifecycle()
    val filteredCreations by viewModel.filteredCreations.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var pendingSaveItem by remember { mutableStateOf<CreationItem?>(null) }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            val target = pendingSaveItem
            pendingSaveItem = null
            if (granted && target != null) {
                viewModel.saveCreationToGallery(target)
            } else {
                viewModel.showMessage("Storage permission is needed to save to Gallery on Android 9 or older.")
            }
        }
    )

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val handleSaveToGallery: (CreationItem) -> Unit = { item ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPerm) {
                viewModel.saveCreationToGallery(item)
            } else {
                pendingSaveItem = item
                legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        } else {
            viewModel.saveCreationToGallery(item)
        }
    }

    val handleShare: (CreationItem) -> Unit = { item ->
        val intent = viewModel.buildShareIntent(item)
        if (intent != null) {
            runCatching {
                context.startActivity(Intent.createChooser(intent, "Share creation"))
            }.onFailure {
                viewModel.showMessage("No app available to share this file.")
            }
        } else {
            viewModel.showMessage("File not found for sharing.")
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepSlateBg)
            .drawBehind {
                // Subtle ambient indigo/violet studio glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(IndigoPrimary.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(size.width * 0.12f, 0f),
                        radius = size.width * 0.85f
                    ),
                    radius = size.width * 0.85f,
                    center = Offset(size.width * 0.12f, 0f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(VioletSecondary.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(size.width * 0.92f, size.height * 0.08f),
                        radius = size.width * 0.72f
                    ),
                    radius = size.width * 0.72f,
                    center = Offset(size.width * 0.92f, size.height * 0.08f)
                )
            }
    ) {
        val isWideLayout = maxWidth >= 600.dp

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = {
                SnackbarHost(snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = SlateSurfaceHigh,
                        contentColor = TextPrimary,
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            },
            bottomBar = {
                if (!isWideLayout) {
                    NavigationBar(
                        containerColor = SlateSurface.copy(alpha = 0.96f),
                        contentColor = TextPrimary,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        StudioTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tabLabel(tab)
                                    )
                                },
                                label = { Text(tabLabel(tab)) },
                                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}"),
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = TextPrimary,
                                    selectedTextColor = IndigoSoft,
                                    indicatorColor = IndigoPrimary.copy(alpha = 0.28f),
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isWideLayout) {
                    NavigationRail(
                        containerColor = SlateSurface.copy(alpha = 0.92f),
                        contentColor = TextPrimary,
                        modifier = Modifier
                            .fillMaxHeight()
                            .statusBarsPadding()
                            .padding(vertical = 8.dp)
                    ) {
                        Spacer(modifier = Modifier.size(8.dp))
                        Image(
                            painter = painterResource(id = R.drawable.freevid_icon_fg_1798018234245),
                            contentDescription = stringResource(R.string.cd_app_logo),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(modifier = Modifier.size(20.dp))
                        StudioTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tabLabel(tab)
                                    )
                                },
                                label = { Text(tabLabel(tab)) },
                                modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}"),
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = TextPrimary,
                                    selectedTextColor = IndigoSoft,
                                    indicatorColor = IndigoPrimary.copy(alpha = 0.28f),
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                )
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    StudioTopHeader(
                        activeTab = activeTab,
                        showLogo = !isWideLayout
                    )

                    Crossfade(
                        targetState = activeTab,
                        label = "studio_tab_crossfade",
                        modifier = Modifier.weight(1f)
                    ) { tab ->
                        when (tab) {
                            StudioTab.VIDEO -> VideoStudioScreen(
                                draft = videoDraft,
                                state = videoState,
                                isWideLayout = isWideLayout,
                                onPromptChange = viewModel::updateVideoPrompt,
                                onAspectRatioChange = viewModel::updateVideoAspectRatio,
                                onStyleChange = viewModel::updateVideoStyle,
                                onDurationChange = viewModel::updateVideoDuration,
                                onAutoEnhanceChange = viewModel::updateVideoAutoEnhance,
                                onCaptionsChange = viewModel::updateVideoCaptions,
                                onRandomSeedChange = viewModel::updateVideoRandomSeed,
                                onCustomSeedChange = viewModel::updateVideoCustomSeed,
                                onAudioPicked = viewModel::setVideoAudioUri,
                                onGenerateClick = viewModel::generateVideo,
                                onCancelClick = viewModel::cancelVideoGeneration,
                                onDismissError = viewModel::clearVideoError,
                                onSaveToGallery = handleSaveToGallery,
                                onShare = handleShare,
                                onRegenerateScene = viewModel::regenerateSingleScene,
                                onUpdateCaption = viewModel::updateSceneCaption
                            )

                            StudioTab.IMAGE -> ImageStudioScreen(
                                draft = imageDraft,
                                state = imageState,
                                isWideLayout = isWideLayout,
                                onBackToVideo = { viewModel.selectTab(StudioTab.VIDEO) },
                                onPromptChange = viewModel::updateImagePrompt,
                                onAspectRatioChange = viewModel::updateImageAspectRatio,
                                onStyleChange = viewModel::updateImageStyle,
                                onAutoEnhanceChange = viewModel::updateImageAutoEnhance,
                                onRandomSeedChange = viewModel::updateImageRandomSeed,
                                onCustomSeedChange = viewModel::updateImageCustomSeed,
                                onGenerateClick = viewModel::generateImage,
                                onCancelClick = viewModel::cancelImageGeneration,
                                onDismissError = viewModel::clearImageError,
                                onSaveToGallery = handleSaveToGallery,
                                onShare = handleShare
                            )

                            StudioTab.CREATIONS -> CreationsScreen(
                                creations = filteredCreations,
                                filter = historyFilter,
                                isWideLayout = isWideLayout,
                                onFilterChange = viewModel::setHistoryFilter,
                                onBackToVideo = { viewModel.selectTab(StudioTab.VIDEO) },
                                onSaveToGallery = handleSaveToGallery,
                                onShare = handleShare,
                                onReusePrompt = viewModel::reusePromptFromCreation,
                                onDelete = viewModel::deleteCreation
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioTopHeader(
    activeTab: StudioTab,
    showLogo: Boolean
) {
    val subtitle = when (activeTab) {
        StudioTab.VIDEO -> stringResource(R.string.video_studio_subtitle)
        StudioTab.IMAGE -> stringResource(R.string.image_studio_subtitle)
        StudioTab.CREATIONS -> stringResource(R.string.creations_subtitle)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (showLogo) {
                Image(
                    painter = painterResource(id = R.drawable.freevid_icon_fg_1798018234245),
                    contentDescription = stringResource(R.string.cd_app_logo),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
                Spacer(modifier = Modifier.width(12.dp))
            }
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = TextPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1
                )
            }
        }

        Surface(
            color = EmeraldContainer,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = EmeraldSuccess,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = "FREE",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = EmeraldSuccess
                )
            }
        }
    }
}

@Composable
private fun tabLabel(tab: StudioTab): String = when (tab) {
    StudioTab.VIDEO -> stringResource(R.string.nav_video)
    StudioTab.IMAGE -> stringResource(R.string.nav_image)
    StudioTab.CREATIONS -> stringResource(R.string.nav_creations)
}

private fun tabIcon(tab: StudioTab, selected: Boolean) = when (tab) {
    StudioTab.VIDEO -> if (selected) Icons.Rounded.MovieCreation else Icons.Outlined.MovieCreation
    StudioTab.IMAGE -> if (selected) Icons.Rounded.Image else Icons.Outlined.Image
    StudioTab.CREATIONS -> if (selected) Icons.Rounded.Collections else Icons.Outlined.Collections
}
