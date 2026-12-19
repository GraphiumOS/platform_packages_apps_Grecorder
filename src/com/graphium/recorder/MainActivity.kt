package com.graphium.recorder

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.graphium.recorder.model.DefaultTargetAppProfiles
import com.graphium.recorder.model.RecordingItem
import com.graphium.recorder.model.RecordingMode
import com.graphium.recorder.service.AudioMixRecorderEngine
import com.graphium.recorder.service.RecorderService
import com.graphium.recorder.service.RecorderStateHolder
import com.graphium.recorder.service.VoipCallMonitorService
import com.graphium.recorder.ui.GrecorderScreen
import com.graphium.recorder.ui.PermissionSnapshot
import com.graphium.recorder.ui.PlaybackUiState
import com.graphium.recorder.ui.theme.GraphiumRecorderTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val app: GrecorderApp
        get() = application as GrecorderApp

    private var permissionSnapshot by mutableStateOf(
        PermissionSnapshot(
            hasMicrophone = false,
            hasNotifications = false,
            hasPrivilegedAudioCapture = false,
        )
    )
    private var installedPackages by mutableStateOf<Set<String>>(emptySet())
    private var selectedMode by mutableStateOf(RecordingMode.VOICE_MIC)
    private var playbackState by mutableStateOf(PlaybackUiState())

    private var pendingMode: RecordingMode? = null
    private var pendingSourceLabel: String? = null
    private var pendingLaunchPackage: String? = null

    private var mediaPlayer: MediaPlayer? = null
    private var playbackTickerJob: Job? = null

    private val runtimePermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissions()
        val mode = pendingMode
        val source = pendingSourceLabel
        val pkg = pendingLaunchPackage
        if (mode != null && source != null && permissionSnapshot.hasMicrophone) {
            pendingMode = null
            pendingSourceLabel = null
            pendingLaunchPackage = null
            beginRecordingFlow(mode, source, pkg)
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val mode = pendingMode ?: return@registerForActivityResult
        val source = pendingSourceLabel ?: mode.title
        val launchPkg = pendingLaunchPackage
        pendingMode = null
        pendingSourceLabel = null
        pendingLaunchPackage = null

        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            RecorderService.start(
                context = this,
                mode = mode,
                sourceAppLabel = source,
                projectionResultCode = result.resultCode,
                projectionData = result.data,
            )
            if (launchPkg != null) {
                launchTargetApp(launchPkg)
            }
        } else {
            Toast.makeText(this, "Capture permission declined", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        selectedMode = app.preferences.settings.value.defaultMode
        refreshPermissions()
        refreshInstalledApps()
        if (app.preferences.settings.value.autoRecordVoipCalls && permissionSnapshot.hasMicrophone) {
            VoipCallMonitorService.setEnabled(this, true)
        }
        lifecycleScope.launch { app.repository.refresh() }

        setContent {
            val recorderState by RecorderStateHolder.state.collectAsState()
            val recordings by app.repository.recordings.collectAsState()
            val settings by app.preferences.settings.collectAsState()

            LaunchedEffect(recorderState.isRecording, settings.keepScreenOnWhileRecording) {
                if (recorderState.isRecording && settings.keepScreenOnWhileRecording) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            GraphiumRecorderTheme {
                GrecorderScreen(
                    recorderState = recorderState,
                    recordings = recordings,
                    settings = settings,
                    permissions = permissionSnapshot,
                    installedPackages = installedPackages,
                    playback = playbackState,
                    selectedMode = selectedMode,
                    onSelectMode = {
                        selectedMode = it
                        app.preferences.update { s -> s.copy(defaultMode = it) }
                    },
                    onStartRecording = { mode, label, launchPkg ->
                        stopPlayback()
                        beginRecordingFlow(mode, label, launchPkg)
                    },
                    onPauseResume = { RecorderService.togglePause(this) },
                    onAddBookmark = { RecorderService.addBookmark(this) },
                    onStopRecording = { RecorderService.stop(this) },
                    onPlayToggle = ::togglePlayback,
                    onSeekTo = ::seekPlayback,
                    onOpenVideo = ::openRecordingExternally,
                    onRename = { item, newTitle ->
                        lifecycleScope.launch { app.repository.rename(item, newTitle) }
                    },
                    onShare = ::shareRecording,
                    onDelete = { item ->
                        if (playbackState.activeItemId == item.id) stopPlayback()
                        lifecycleScope.launch { app.repository.delete(item) }
                    },
                    onRequestPermissions = ::requestCorePermissions,
                    onUpdateSettings = { transform ->
                        val prevAuto = app.preferences.settings.value.autoRecordVoipCalls
                        app.preferences.update(transform)
                        val nextAuto = app.preferences.settings.value.autoRecordVoipCalls
                        if (nextAuto != prevAuto) {
                            if (nextAuto && !permissionSnapshot.hasMicrophone) {
                                requestCorePermissions()
                            }
                            VoipCallMonitorService.setEnabled(this, nextAuto)
                        }
                    },
                    onDismissError = { RecorderStateHolder.clearError() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        refreshInstalledApps()
        lifecycleScope.launch { app.repository.refresh() }
    }

    override fun onDestroy() {
        stopPlayback()
        super.onDestroy()
    }

    private fun refreshPermissions() {
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else true
        val hasPrivAudio = AudioMixRecorderEngine.hasPrivilegedVoipPermissions(this)

        permissionSnapshot = PermissionSnapshot(
            hasMicrophone = hasMic,
            hasNotifications = hasNotif,
            hasPrivilegedAudioCapture = hasPrivAudio,
        )
    }

    private fun refreshInstalledApps() {
        val pm = packageManager
        installedPackages = DefaultTargetAppProfiles.all
            .mapNotNull { it.packageName }
            .filter { pkg ->
                runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
            }
            .toSet()
    }

    private fun requestCorePermissions() {
        val toRequest = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            toRequest += Manifest.permission.POST_NOTIFICATIONS
        }
        runtimePermissionsLauncher.launch(toRequest.toTypedArray())
    }

    private fun beginRecordingFlow(
        mode: RecordingMode,
        sourceLabel: String,
        launchPackage: String?,
    ) {
        refreshPermissions()
        if (!permissionSnapshot.hasMicrophone) {
            pendingMode = mode
            pendingSourceLabel = sourceLabel
            pendingLaunchPackage = launchPackage
            requestCorePermissions()
            return
        }

        val canUseZeroPromptVoip =
            (mode == RecordingMode.DUAL_MIX_CALL || mode == RecordingMode.APP_INTERNAL_AUDIO) &&
                permissionSnapshot.hasPrivilegedAudioCapture

        if (mode.requiresMediaProjection && !canUseZeroPromptVoip) {
            pendingMode = mode
            pendingSourceLabel = sourceLabel
            pendingLaunchPackage = launchPackage
            val mgr = getSystemService(MediaProjectionManager::class.java)
            mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
        } else {
            RecorderService.start(
                context = this,
                mode = mode,
                sourceAppLabel = sourceLabel,
            )
            if (launchPackage != null) {
                launchTargetApp(launchPackage)
            }
        }
    }

    private fun launchTargetApp(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(launchIntent) }
        }
    }

    private fun togglePlayback(item: RecordingItem) {
        if (playbackState.activeItemId == item.id && mediaPlayer != null) {
            val mp = mediaPlayer!!
            if (mp.isPlaying) {
                mp.pause()
                playbackState = playbackState.copy(isPlaying = false)
            } else {
                mp.start()
                playbackState = playbackState.copy(isPlaying = true)
            }
            return
        }

        stopPlayback()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(item.file.absolutePath)
                prepare()
                setOnCompletionListener {
                    playbackState = playbackState.copy(isPlaying = false, positionMs = 0L)
                }
                start()
            }
            mediaPlayer = mp
            playbackState = PlaybackUiState(
                activeItemId = item.id,
                isPlaying = true,
                positionMs = 0L,
                durationMs = mp.duration.toLong().coerceAtLeast(item.durationMs),
            )
            playbackTickerJob = lifecycleScope.launch {
                while (isActive && mediaPlayer != null) {
                    val player = mediaPlayer ?: break
                    if (player.isPlaying) {
                        playbackState = playbackState.copy(positionMs = player.currentPosition.toLong())
                    }
                    delay(200L)
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Could not play recording: ${e.message}", Toast.LENGTH_SHORT).show()
            stopPlayback()
        }
    }

    private fun seekPlayback(positionMs: Long) {
        val mp = mediaPlayer ?: return
        runCatching {
            mp.seekTo(positionMs.toInt().coerceIn(0, mp.duration.coerceAtLeast(0)))
            playbackState = playbackState.copy(positionMs = positionMs)
        }
    }

    private fun stopPlayback() {
        playbackTickerJob?.cancel()
        playbackTickerJob = null
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        playbackState = PlaybackUiState()
    }

    private fun openRecordingExternally(item: RecordingItem) {
        val uri = app.repository.shareUriFor(item)
        val mime = if (item.isVideo) "video/mp4" else "audio/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, item.title)) }
            .onFailure { Toast.makeText(this, "No app found to open recording", Toast.LENGTH_SHORT).show() }
    }

    private fun shareRecording(item: RecordingItem) {
        val uri = app.repository.shareUriFor(item)
        val mime = if (item.isVideo) "video/mp4" else "audio/*"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, item.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Share ${item.title}")) }
    }
}
