package com.graphium.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.graphium.recorder.data.RecorderSettings
import com.graphium.recorder.model.AudioFormatOption
import com.graphium.recorder.model.DefaultTargetAppProfiles
import com.graphium.recorder.model.QualityPreset
import com.graphium.recorder.model.RecorderState
import com.graphium.recorder.model.RecordingItem
import com.graphium.recorder.model.RecordingMode
import com.graphium.recorder.model.TargetAppProfile
import com.graphium.recorder.service.RecorderService
import com.graphium.recorder.ui.theme.GraphiumRecordCrimson
import com.graphium.recorder.ui.theme.GraphiumRecordMint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class RecorderTab(val label: String, val icon: ImageVector) {
    STUDIO("Studio", Icons.Rounded.GraphicEq),
    APPS("Apps", Icons.Rounded.Apps),
    LIBRARY("Library", Icons.Rounded.LibraryMusic),
    SETTINGS("Settings", Icons.Rounded.Tune),
}

data class PermissionSnapshot(
    val hasMicrophone: Boolean,
    val hasNotifications: Boolean,
    val hasPrivilegedAudioCapture: Boolean,
)

data class PlaybackUiState(
    val activeItemId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

@Composable
fun GrecorderScreen(
    recorderState: RecorderState,
    recordings: List<RecordingItem>,
    settings: RecorderSettings,
    permissions: PermissionSnapshot,
    installedPackages: Set<String>,
    playback: PlaybackUiState,
    selectedMode: RecordingMode,
    onSelectMode: (RecordingMode) -> Unit,
    onStartRecording: (mode: RecordingMode, sourceLabel: String, launchPackage: String?) -> Unit,
    onPauseResume: () -> Unit,
    onAddBookmark: () -> Unit,
    onStopRecording: () -> Unit,
    onPlayToggle: (RecordingItem) -> Unit,
    onSeekTo: (Long) -> Unit,
    onOpenVideo: (RecordingItem) -> Unit,
    onRename: (RecordingItem, String) -> Unit,
    onShare: (RecordingItem) -> Unit,
    onDelete: (RecordingItem) -> Unit,
    onRequestPermissions: () -> Unit,
    onUpdateSettings: ((RecorderSettings) -> RecorderSettings) -> Unit,
    onDismissError: () -> Unit,
) {
    var activeTab by remember { mutableStateOf(RecorderTab.STUDIO) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                // Top Graphium Header
                GraphiumTopHeader(
                    activeTab = activeTab,
                    recorderState = recorderState,
                    onJumpToStudio = { activeTab = RecorderTab.STUDIO },
                )

                // Error Banner if any
                AnimatedVisibility(visible = recorderState.errorMessage != null) {
                    recorderState.errorMessage?.let { msg ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = msg,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onDismissError) {
                                Text("Dismiss")
                            }
                        }
                    }
                }

                // Missing Microphone Permission Banner
                AnimatedVisibility(visible = !permissions.hasMicrophone) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Microphone permission needed for voice & call recording",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        TextButton(onClick = onRequestPermissions) {
                            Text("Grant")
                        }
                    }
                }

                // Main Tab Content
                Box(modifier = Modifier.weight(1f)) {
                    AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                        label = "tabTransition",
                    ) { tab ->
                        when (tab) {
                            RecorderTab.STUDIO -> StudioTab(
                                state = recorderState,
                                selectedMode = selectedMode,
                                onSelectMode = onSelectMode,
                                onStart = { onStartRecording(selectedMode, selectedMode.title, null) },
                                onPauseResume = onPauseResume,
                                onAddBookmark = onAddBookmark,
                                onStop = onStopRecording,
                            )
                            RecorderTab.APPS -> AppsBackgroundTab(
                                isRecording = recorderState.isRecording,
                                activeSource = recorderState.sourceAppLabel,
                                installedPackages = installedPackages,
                                hasPrivilegedVoipCapture = permissions.hasPrivilegedAudioCapture,
                                autoRecordVoipCalls = settings.autoRecordVoipCalls,
                                onToggleAutoRecordVoip = { enabled ->
                                    onUpdateSettings { it.copy(autoRecordVoipCalls = enabled) }
                                },
                                onRecordAndLaunch = { profile, mode ->
                                    onStartRecording(mode, profile.name, profile.packageName)
                                },
                                onStopRecording = onStopRecording,
                            )
                            RecorderTab.LIBRARY -> LibraryTab(
                                recordings = recordings,
                                playback = playback,
                                onPlayToggle = onPlayToggle,
                                onSeekTo = onSeekTo,
                                onOpenVideo = onOpenVideo,
                                onRename = onRename,
                                onShare = onShare,
                                onDelete = onDelete,
                            )
                            RecorderTab.SETTINGS -> SettingsTab(
                                settings = settings,
                                permissions = permissions,
                                onRequestPermissions = onRequestPermissions,
                                onUpdateSettings = onUpdateSettings,
                            )
                        }
                    }
                }
            }

            // Floating Graphium Pill Bottom Navigation Bar
            FloatingPillNavBar(
                selectedTab = activeTab,
                onSelect = { activeTab = it },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 14.dp, start = 18.dp, end = 18.dp),
            )
        }
    }
}

@Composable
private fun GraphiumTopHeader(
    activeTab: RecorderTab,
    recorderState: RecorderState,
    onJumpToStudio: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (recorderState.isRecording) GraphiumRecordCrimson else MaterialTheme.colorScheme.primary)
                )
                Text(
                    text = if (recorderState.isRecording) "BACKGROUND CAPTURE ACTIVE" else "GRAPHIUM // RECORDER",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.4.sp,
                    color = if (recorderState.isRecording) GraphiumRecordCrimson else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = when (activeTab) {
                    RecorderTab.STUDIO -> "Recorder Studio"
                    RecorderTab.APPS -> "App & Call Capture"
                    RecorderTab.LIBRARY -> "Recordings"
                    RecorderTab.SETTINGS -> "Studio Settings"
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (recorderState.isRecording && activeTab != RecorderTab.STUDIO) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(GraphiumRecordCrimson.copy(alpha = 0.16f))
                    .border(1.dp, GraphiumRecordCrimson.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                    .clickable(onClick = onJumpToStudio)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(GraphiumRecordCrimson)
                )
                Text(
                    text = RecorderService.formatDuration(recorderState.elapsedMs),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = GraphiumRecordCrimson,
                )
            }
        }
    }
}

@Composable
private fun StudioTab(
    state: RecorderState,
    selectedMode: RecordingMode,
    onSelectMode: (RecordingMode) -> Unit,
    onStart: () -> Unit,
    onPauseResume: () -> Unit,
    onAddBookmark: () -> Unit,
    onStop: () -> Unit,
) {
    val activeMode = if (state.isRecording) state.mode else selectedMode
    val infiniteTransition = rememberInfiniteTransition(label = "recPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(bottom = 112.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Mode Selector Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RecordingMode.entries.forEach { mode ->
                val selected = activeMode == mode
                FilterChip(
                    selected = selected,
                    enabled = !state.isRecording,
                    onClick = { onSelectMode(mode) },
                    label = { Text(mode.shortLabel) },
                    leadingIcon = {
                        Icon(
                            imageVector = when (mode) {
                                RecordingMode.VOICE_MIC -> Icons.Rounded.Mic
                                RecordingMode.APP_INTERNAL_AUDIO -> Icons.Rounded.Headphones
                                RecordingMode.DUAL_MIX_CALL -> Icons.Rounded.GraphicEq
                                RecordingMode.SCREEN_AND_AUDIO -> Icons.Rounded.Videocam
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
        }

        // Hero Waveform + Timer Stage Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(
                    width = 1.dp,
                    color = if (state.isRecording) GraphiumRecordCrimson.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(28.dp),
                )
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Mode & Source Badge
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (state.isRecording) GraphiumRecordCrimson.copy(alpha = 0.14f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                state.isRecording && !state.isPaused -> GraphiumRecordCrimson.copy(alpha = pulseAlpha)
                                state.isRecording && state.isPaused -> Color(0xFFF59E0B)
                                else -> MaterialTheme.colorScheme.primary
                            }
                        )
                )
                Text(
                    text = if (state.isRecording) {
                        "${if (state.isPaused) "PAUSED" else "LIVE"} • ${state.sourceAppLabel}"
                    } else {
                        activeMode.title
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.height(14.dp))

            // Monospace Timer
            Text(
                text = RecorderService.formatDuration(state.elapsedMs),
                fontSize = 48.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1).sp,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(Modifier.height(6.dp))

            Text(
                text = activeMode.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(22.dp))

            // Live Reactive Waveform Canvas
            val barColorActive = if (state.isRecording) GraphiumRecordCrimson else MaterialTheme.colorScheme.primary
            val barColorMuted = MaterialTheme.colorScheme.outlineVariant
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp),
            ) {
                val amps = state.amplitudes
                val count = amps.size.coerceAtLeast(1)
                val gap = 4.dp.toPx()
                val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2.dp.toPx())
                val centerY = size.height / 2f

                amps.forEachIndexed { idx, amp ->
                    val h = (amp * size.height * 0.92f).coerceIn(6.dp.toPx(), size.height)
                    val x = idx * (barW + gap)
                    val color = if (state.isRecording) {
                        if (idx >= count - 10) barColorActive else barColorActive.copy(alpha = 0.65f)
                    } else {
                        barColorMuted.copy(alpha = 0.55f)
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, centerY - h / 2f),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }

            // Live Bookmarks strip
            if (state.bookmarks.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.bookmarks.forEach { bm ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "${bm.label} • ${RecorderService.formatDuration(bm.timestampMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
        }

        // Studio Control Deck
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left control: Pause / Resume
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(enabled = state.isRecording, onClick = onPauseResume),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    contentDescription = if (state.isPaused) "Resume" else "Pause",
                    tint = if (state.isRecording) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                    modifier = Modifier.size(26.dp),
                )
            }

            // Center hero trigger: Record / Stop
            val triggerBg by animateColorAsState(
                targetValue = if (state.isRecording) GraphiumRecordCrimson else MaterialTheme.colorScheme.primary,
                animationSpec = tween(220),
                label = "triggerBg",
            )
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .background(triggerBg.copy(alpha = 0.16f))
                    .padding(7.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                if (state.isRecording) GraphiumRecordCrimson else MaterialTheme.colorScheme.primary,
                                if (state.isRecording) Color(0xFFBE123C) else MaterialTheme.colorScheme.tertiary,
                            )
                        )
                    )
                    .clickable {
                        if (state.isRecording) onStop() else onStart()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (state.isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                    contentDescription = if (state.isRecording) "Stop recording" else "Start recording",
                    tint = Color.White,
                    modifier = Modifier.size(36.dp),
                )
            }

            // Right control: Add Timestamp Bookmark
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(enabled = state.isRecording, onClick = onAddBookmark),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.BookmarkAdd,
                    contentDescription = "Add Marker",
                    tint = if (state.isRecording) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        // Background Tip Card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Apps,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Background App Recording Ready",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Switch to WhatsApp, Instagram, or lock your screen — recording continues in the background with notification controls & Quick Settings tile.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AppsBackgroundTab(
    isRecording: Boolean,
    activeSource: String,
    installedPackages: Set<String>,
    hasPrivilegedVoipCapture: Boolean,
    autoRecordVoipCalls: Boolean,
    onToggleAutoRecordVoip: (Boolean) -> Unit,
    onRecordAndLaunch: (TargetAppProfile, RecordingMode) -> Unit,
    onStopRecording: () -> Unit,
) {
    var captureMode by remember { mutableStateOf(RecordingMode.DUAL_MIX_CALL) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(
                        width = if (autoRecordVoipCalls) 1.5.dp else 1.dp,
                        color = if (autoRecordVoipCalls) GraphiumRecordMint else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(24.dp),
                    )
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Auto-Record App Calls",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (hasPrivilegedVoipCapture) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(GraphiumRecordMint.copy(alpha = 0.16f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "VOIP DIRECT",
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = GraphiumRecordMint,
                                    )
                                }
                            }
                        }
                        Text(
                            text = "Automatically captures both sides of WhatsApp, Instagram, Telegram, Signal, Meet & Zoom calls in background with no prompt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoRecordVoipCalls,
                        onCheckedChange = onToggleAutoRecordVoip,
                    )
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        RecordingMode.DUAL_MIX_CALL,
                        RecordingMode.APP_INTERNAL_AUDIO,
                        RecordingMode.SCREEN_AND_AUDIO,
                    ).forEach { mode ->
                        FilterChip(
                            selected = captureMode == mode,
                            onClick = { captureMode = mode },
                            label = { Text(mode.shortLabel) },
                        )
                    }
                }
                Text(
                    text = captureMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(DefaultTargetAppProfiles.all, key = { it.id }) { profile ->
            val isInstalled = profile.packageName == null || profile.packageName in installedPackages
            val accent = Color(profile.accentHex)
            val isThisActive = isRecording && activeSource.equals(profile.name, ignoreCase = true)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(
                        width = if (isThisActive) 1.5.dp else 1.dp,
                        color = if (isThisActive) GraphiumRecordCrimson else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(22.dp),
                    )
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = profile.name.take(2).uppercase(Locale.ROOT),
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        fontSize = 15.sp,
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = profile.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (profile.packageName != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (isInstalled) GraphiumRecordMint.copy(alpha = 0.16f)
                                        else MaterialTheme.colorScheme.surfaceContainerHighest
                                    )
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (isInstalled) "Installed" else "Not installed",
                                    fontSize = 10.sp,
                                    color = if (isInstalled) GraphiumRecordMint else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                    Text(
                        text = profile.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }

                if (isThisActive) {
                    Button(
                        onClick = onStopRecording,
                        colors = ButtonDefaults.buttonColors(containerColor = GraphiumRecordCrimson),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Rounded.Stop, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop", fontSize = 12.sp)
                    }
                } else {
                    Button(
                        enabled = !isRecording,
                        onClick = { onRecordAndLaunch(profile, captureMode) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = if (profile.packageName != null && isInstalled) Icons.Rounded.OpenInNew
                            else Icons.Rounded.FiberManualRecord,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (profile.packageName != null && isInstalled) "Rec & Open" else "Record",
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryTab(
    recordings: List<RecordingItem>,
    playback: PlaybackUiState,
    onPlayToggle: (RecordingItem) -> Unit,
    onSeekTo: (Long) -> Unit,
    onOpenVideo: (RecordingItem) -> Unit,
    onRename: (RecordingItem, String) -> Unit,
    onShare: (RecordingItem) -> Unit,
    onDelete: (RecordingItem) -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("All") }
    var renamingItem by remember { mutableStateOf<RecordingItem?>(null) }
    var renameText by remember { mutableStateOf("") }

    val filtered = remember(recordings, searchQuery, selectedFilter) {
        recordings.filter { item ->
            val matchesFilter = when (selectedFilter) {
                "Voice" -> item.mode == RecordingMode.VOICE_MIC
                "Apps & Calls" -> item.mode == RecordingMode.DUAL_MIX_CALL || item.mode == RecordingMode.APP_INTERNAL_AUDIO
                "Screen" -> item.isVideo || item.mode == RecordingMode.SCREEN_AND_AUDIO
                else -> true
            }
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            val matchesSearch = q.isEmpty() ||
                item.title.lowercase(Locale.ROOT).contains(q) ||
                item.sourceAppLabel.lowercase(Locale.ROOT).contains(q)
            matchesFilter && matchesSearch
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search recordings or app name…") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("All", "Voice", "Apps & Calls", "Screen").forEach { label ->
                FilterChip(
                    selected = selectedFilter == label,
                    onClick = { selectedFilter = label },
                    label = { Text(label) },
                )
            }
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 100.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.LibraryMusic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "No recordings yet",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Start a voice, WhatsApp/Instagram, or screen capture from Studio or Apps.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(filtered, key = { it.id }) { item ->
                    val isCurrent = playback.activeItemId == item.id
                    RecordingItemCard(
                        item = item,
                        isPlaying = isCurrent && playback.isPlaying,
                        isExpandedPlayer = isCurrent && !item.isVideo,
                        positionMs = if (isCurrent) playback.positionMs else 0L,
                        durationMs = if (isCurrent && playback.durationMs > 0L) playback.durationMs else item.durationMs,
                        onPlayToggle = {
                            if (item.isVideo) onOpenVideo(item) else onPlayToggle(item)
                        },
                        onSeekTo = onSeekTo,
                        onRename = {
                            renamingItem = item
                            renameText = item.title
                        },
                        onShare = { onShare(item) },
                        onDelete = { onDelete(item) },
                    )
                }
            }
        }
    }

    renamingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { renamingItem = null },
            title = { Text("Rename Recording") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRename(item, renameText)
                    renamingItem = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingItem = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun RecordingItemCard(
    item: RecordingItem,
    isPlaying: Boolean,
    isExpandedPlayer: Boolean,
    positionMs: Long,
    durationMs: Long,
    onPlayToggle: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val dateLabel = remember(item.createdAtMs) {
        SimpleDateFormat("MMM d • HH:mm", Locale.getDefault()).format(Date(item.createdAtMs))
    }
    val sizeLabel = remember(item.sizeBytes) {
        when {
            item.sizeBytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", item.sizeBytes / (1024f * 1024f))
            else -> String.format(Locale.US, "%.0f KB", (item.sizeBytes / 1024f).coerceAtLeast(1f))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                1.dp,
                if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(22.dp),
            )
            .padding(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(
                        if (isPlaying) GraphiumRecordCrimson else MaterialTheme.colorScheme.primaryContainer
                    )
                    .clickable(onClick = onPlayToggle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = when {
                        item.isVideo -> Icons.Rounded.Videocam
                        isPlaying -> Icons.Rounded.Pause
                        else -> Icons.Rounded.PlayArrow
                    },
                    contentDescription = "Play",
                    tint = if (isPlaying) Color.White else MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${item.mode.shortLabel} • ${RecorderService.formatDuration(item.durationMs)} • $sizeLabel • $dateLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(onClick = onRename) {
                Icon(Icons.Rounded.Edit, "Rename", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onShare) {
                Icon(Icons.Rounded.Share, "Share", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Rounded.DeleteOutline, "Delete", modifier = Modifier.size(19.dp))
            }
        }

        if (isExpandedPlayer) {
            Spacer(Modifier.height(8.dp))
            val maxDur = durationMs.coerceAtLeast(1L)
            Slider(
                value = positionMs.coerceIn(0L, maxDur).toFloat(),
                onValueChange = { onSeekTo(it.toLong()) },
                valueRange = 0f..maxDur.toFloat(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = RecorderService.formatDuration(positionMs),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = RecorderService.formatDuration(durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        if (item.bookmarks.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item.bookmarks.forEach { bm ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .clickable {
                                if (!item.isVideo) {
                                    if (!isExpandedPlayer) onPlayToggle()
                                    onSeekTo(bm.timestampMs)
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${bm.label} (${RecorderService.formatDuration(bm.timestampMs)})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    settings: RecorderSettings,
    permissions: PermissionSnapshot,
    onRequestPermissions: () -> Unit,
    onUpdateSettings: ((RecorderSettings) -> RecorderSettings) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Permissions & Privileged Status Panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Permissions & System Access",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            PermissionStatusRow("Microphone (Voice & Calls)", permissions.hasMicrophone)
            PermissionStatusRow("Notifications (Background Controls)", permissions.hasNotifications)
            PermissionStatusRow("Privileged VoIP Call Capture (WhatsApp / IG)", permissions.hasPrivilegedAudioCapture)
            if (!permissions.hasMicrophone || !permissions.hasNotifications) {
                OutlinedButton(
                    onClick = onRequestPermissions,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Grant Required Permissions")
                }
            }
        }

        // Format & Quality Panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Audio Format & Quality",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AudioFormatOption.entries.forEach { opt ->
                    FilterChip(
                        selected = settings.audioFormat == opt,
                        onClick = { onUpdateSettings { it.copy(audioFormat = opt) } },
                        label = { Text(opt.label) },
                    )
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QualityPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = settings.qualityPreset == preset,
                        onClick = { onUpdateSettings { it.copy(qualityPreset = preset) } },
                        label = { Text(preset.label) },
                    )
                }
            }
        }

        // Audio Processing & Storage Toggles
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            SettingSwitchRow(
                title = "Auto-Record App Calls (WhatsApp / IG / VoIP)",
                subtitle = "Detect active app calls automatically & record both sides in background",
                checked = settings.autoRecordVoipCalls,
                onCheckedChange = { v -> onUpdateSettings { it.copy(autoRecordVoipCalls = v) } },
            )
            SettingSwitchRow(
                title = "Hardware Noise Suppression",
                subtitle = "Reduces background hum during voice & WhatsApp/Instagram calls",
                checked = settings.noiseSuppression,
                onCheckedChange = { v -> onUpdateSettings { it.copy(noiseSuppression = v) } },
            )
            SettingSwitchRow(
                title = "Automatic Gain Control",
                subtitle = "Balances voice loudness automatically",
                checked = settings.autoGainControl,
                onCheckedChange = { v -> onUpdateSettings { it.copy(autoGainControl = v) } },
            )
            SettingSwitchRow(
                title = "Save Copy to Music / Movies",
                subtitle = "Makes recordings visible in Files & Gallery automatically",
                checked = settings.exportToPublicMedia,
                onCheckedChange = { v -> onUpdateSettings { it.copy(exportToPublicMedia = v) } },
            )
            SettingSwitchRow(
                title = "Keep Screen On in Studio",
                subtitle = "Prevent screen sleep while monitoring live waveform",
                checked = settings.keepScreenOnWhileRecording,
                onCheckedChange = { v -> onUpdateSettings { it.copy(keepScreenOnWhileRecording = v) } },
            )
        }
    }
}

@Composable
private fun PermissionStatusRow(label: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = if (granted) GraphiumRecordMint else Color(0xFFF59E0B),
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = if (granted) "Granted" else "Needed",
                style = MaterialTheme.typography.labelMedium,
                color = if (granted) GraphiumRecordMint else Color(0xFFF59E0B),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun FloatingPillNavBar(
    selectedTab: RecorderTab,
    onSelect: (RecorderTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RecorderTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                    )
                    .clickable { onSelect(tab) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tab.label,
                    tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                if (selected) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}
