package com.graphium.recorder.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.graphium.recorder.GrecorderApp
import com.graphium.recorder.MainActivity
import com.graphium.recorder.R
import com.graphium.recorder.model.AudioFormatOption
import com.graphium.recorder.model.RecorderState
import com.graphium.recorder.model.RecordingBookmark
import com.graphium.recorder.model.RecordingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RecorderStateHolder {
    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    internal fun update(block: (RecorderState) -> RecorderState) {
        _state.update(block)
    }

    internal fun pushAmplitude(amp: Float) {
        _state.update { s ->
            val next = s.amplitudes.drop(1) + amp.coerceIn(0.05f, 1f)
            s.copy(amplitudes = next)
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }
}

/**
 * Persistent background foreground service supporting:
 * - Studio Voice / Microphone recording (M4A or WAV)
 * - Internal App Audio capture (Instagram, YouTube, Spotify, etc.)
 * - Dual-Mix Mic + Internal App Audio capture (WhatsApp, Instagram, Telegram, Meet, Zoom calls)
 * - Background Screen + Audio video recording (MP4)
 *
 * Keeps recording reliably across app switches and screen-off with live notification controls.
 */
class RecorderService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaRecorder: MediaRecorder? = null
    private var audioMixEngine: AudioMixRecorderEngine? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null

    private var activeFile: File? = null
    private var activeMode: RecordingMode = RecordingMode.VOICE_MIC
    private var activeSourceApp: String = "Voice Studio"
    private var tickerJob: Job? = null

    private var startClockMs = 0L
    private var accumulatedMs = 0L
    private var isPaused = false
    private var isStopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val modeName = intent.getStringExtra(EXTRA_MODE) ?: RecordingMode.VOICE_MIC.name
                val mode = runCatching { RecordingMode.valueOf(modeName) }.getOrDefault(RecordingMode.VOICE_MIC)
                val sourceLabel = intent.getStringExtra(EXTRA_SOURCE_APP).orEmpty().ifBlank { mode.title }
                val projResultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
                val projData = intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                if (isStopping) {
                    // A foreground start must be answered; the save in progress then stops it
                    startForeground(
                        NOTIFICATION_ID,
                        buildNotification(sourceLabel, mode, elapsedMs = 0L, paused = false),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                    )
                } else {
                    startRecording(mode, sourceLabel, projResultCode, projData)
                }
            }
            ACTION_PAUSE_RESUME -> togglePauseResume()
            ACTION_BOOKMARK -> addBookmark()
            ACTION_STOP -> stopRecordingAndFinish()
        }
        return START_NOT_STICKY
    }

    private fun startRecording(
        mode: RecordingMode,
        sourceAppLabel: String,
        projResultCode: Int,
        projData: Intent?,
    ) {
        if (RecorderStateHolder.state.value.isRecording) return

        val app = application as GrecorderApp
        val settings = app.preferences.settings.value

        activeMode = mode
        activeSourceApp = sourceAppLabel
        isPaused = false
        accumulatedMs = 0L

        val canUsePrivilegedAudio =
            (mode == RecordingMode.APP_INTERNAL_AUDIO || mode == RecordingMode.DUAL_MIX_CALL) &&
                AudioMixRecorderEngine.hasPrivilegedVoipPermissions(this)
        val needsProjection =
            mode == RecordingMode.SCREEN_AND_AUDIO ||
                (mode.requiresMediaProjection && !canUsePrivilegedAudio)
        val hasProjectionGrant = projResultCode == Activity.RESULT_OK && projData != null

        val fgsType = if (needsProjection && hasProjectionGrant) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }

        // Must enter foreground BEFORE obtaining MediaProjection on Android 14+
        startForeground(
            NOTIFICATION_ID,
            buildNotification(sourceAppLabel, mode, elapsedMs = 0L, paused = false),
            fgsType,
        )

        acquireWakeLock()

        try {
            if (needsProjection) {
                if (!hasProjectionGrant || projData == null) {
                    throw IllegalStateException("Screen/internal audio capture permission is required for ${mode.title}.")
                }
                val mgr = getSystemService(MediaProjectionManager::class.java)
                val projection = mgr.getMediaProjection(projResultCode, projData)
                    ?: throw IllegalStateException("Could not initialize MediaProjection.")
                projection.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (RecorderStateHolder.state.value.isRecording) {
                            stopRecordingAndFinish()
                        }
                    }
                }, null)
                mediaProjection = projection
            }

            when (mode) {
                RecordingMode.VOICE_MIC -> {
                    if (settings.audioFormat == AudioFormatOption.WAV_PCM) {
                        val file = app.repository.createOutputFile(mode, sourceAppLabel, "wav")
                        activeFile = file
                        audioMixEngine = AudioMixRecorderEngine(
                            context = this,
                            outputFile = file,
                            requestedSampleRateHz = settings.qualityPreset.sampleRateHz,
                            usePrivilegedVoipCapture = false,
                            mediaProjection = null,
                            includeMicrophone = true,
                            enableNoiseSuppression = settings.noiseSuppression,
                            enableAutoGain = settings.autoGainControl,
                            onAmplitude = { amp -> RecorderStateHolder.pushAmplitude(amp) },
                        ).also { it.start() }
                    } else {
                        val file = app.repository.createOutputFile(mode, sourceAppLabel, "m4a")
                        activeFile = file
                        mediaRecorder = MediaRecorder(this).apply {
                            setAudioSource(MediaRecorder.AudioSource.MIC)
                            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                            setAudioSamplingRate(settings.qualityPreset.sampleRateHz)
                            setAudioEncodingBitRate(settings.qualityPreset.bitRateBps)
                            setAudioChannels(1)
                            setOutputFile(file.absolutePath)
                            prepare()
                            start()
                        }
                    }
                }

                RecordingMode.APP_INTERNAL_AUDIO, RecordingMode.DUAL_MIX_CALL -> {
                    val file = app.repository.createOutputFile(mode, sourceAppLabel, "wav")
                    activeFile = file
                    audioMixEngine = AudioMixRecorderEngine(
                        context = this,
                        outputFile = file,
                        requestedSampleRateHz = settings.qualityPreset.sampleRateHz,
                        usePrivilegedVoipCapture = canUsePrivilegedAudio,
                        mediaProjection = mediaProjection,
                        includeMicrophone = mode == RecordingMode.DUAL_MIX_CALL,
                        enableNoiseSuppression = settings.noiseSuppression,
                        enableAutoGain = settings.autoGainControl,
                        onAmplitude = { amp -> RecorderStateHolder.pushAmplitude(amp) },
                    ).also { it.start() }
                }

                RecordingMode.SCREEN_AND_AUDIO -> {
                    val file = app.repository.createOutputFile(mode, sourceAppLabel, "mp4")
                    activeFile = file
                    val wm = getSystemService(WindowManager::class.java)
                    val bounds = wm.currentWindowMetrics.bounds
                    val densityDpi = resources.displayMetrics.densityDpi
                    // Scale down cleanly to max 1080p even width/height for hardware encoder compatibility
                    val scale = minOf(1f, 1080f / maxOf(bounds.width(), bounds.height()).coerceAtLeast(1))
                    val videoW = ((bounds.width() * scale).toInt() / 2) * 2
                    val videoH = ((bounds.height() * scale).toInt() / 2) * 2

                    val mr = MediaRecorder(this).apply {
                        setAudioSource(MediaRecorder.AudioSource.MIC)
                        setVideoSource(MediaRecorder.VideoSource.SURFACE)
                        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setVideoEncodingBitRate(6_000_000)
                        setVideoFrameRate(30)
                        setVideoSize(videoW.coerceAtLeast(360), videoH.coerceAtLeast(640))
                        setAudioSamplingRate(settings.qualityPreset.sampleRateHz)
                        setAudioEncodingBitRate(settings.qualityPreset.bitRateBps)
                        setOutputFile(file.absolutePath)
                        prepare()
                    }
                    virtualDisplay = mediaProjection!!.createVirtualDisplay(
                        "GrecorderScreen",
                        videoW.coerceAtLeast(360),
                        videoH.coerceAtLeast(640),
                        densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        mr.surface,
                        null,
                        null,
                    )
                    mr.start()
                    mediaRecorder = mr
                }
            }

            startClockMs = SystemClock.elapsedRealtime()
            RecorderStateHolder.update {
                RecorderState(
                    isRecording = true,
                    isPaused = false,
                    elapsedMs = 0L,
                    mode = mode,
                    sourceAppLabel = sourceAppLabel,
                    amplitudes = List(48) { 0.08f },
                    bookmarks = emptyList(),
                    statusNote = "Recording in background • ${mode.shortLabel}",
                )
            }
            RecorderTileService.requestTileUpdate(this)
            startTicker()
        } catch (t: Throwable) {
            releaseAllResources()
            RecorderStateHolder.update {
                it.copy(
                    isRecording = false,
                    isPaused = false,
                    errorMessage = t.message ?: "Failed to start recording",
                )
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            var lastNotifSec = -1L
            while (isActive && RecorderStateHolder.state.value.isRecording) {
                val nowElapsed = if (isPaused) {
                    accumulatedMs
                } else {
                    accumulatedMs + (SystemClock.elapsedRealtime() - startClockMs)
                }

                // Poll MediaRecorder amplitude when active (PCM engine pushes its own RMS amplitudes)
                val mr = mediaRecorder
                if (mr != null && !isPaused) {
                    val rawAmp = runCatching { mr.maxAmplitude }.getOrDefault(0)
                    val normalized = (rawAmp / 16000f).coerceIn(0.06f, 1f)
                    RecorderStateHolder.pushAmplitude(normalized)
                } else if (isPaused) {
                    RecorderStateHolder.pushAmplitude(0.04f)
                }

                RecorderStateHolder.update { it.copy(elapsedMs = nowElapsed) }

                val sec = nowElapsed / 1000L
                if (sec != lastNotifSec) {
                    lastNotifSec = sec
                    updateNotification(nowElapsed)
                }
                delay(80L)
            }
        }
    }

    private fun togglePauseResume() {
        if (isStopping || !RecorderStateHolder.state.value.isRecording) return
        if (!isPaused) {
            accumulatedMs += (SystemClock.elapsedRealtime() - startClockMs)
            isPaused = true
            runCatching { mediaRecorder?.pause() }
            audioMixEngine?.setPaused(true)
        } else {
            startClockMs = SystemClock.elapsedRealtime()
            isPaused = false
            runCatching { mediaRecorder?.resume() }
            audioMixEngine?.setPaused(false)
        }
        RecorderStateHolder.update { it.copy(isPaused = isPaused) }
        updateNotification(accumulatedMs)
    }

    private fun addBookmark() {
        val state = RecorderStateHolder.state.value
        if (!state.isRecording) return
        val nextNum = state.bookmarks.size + 1
        val marker = RecordingBookmark(
            timestampMs = state.elapsedMs,
            label = "Marker $nextNum",
        )
        RecorderStateHolder.update { it.copy(bookmarks = it.bookmarks + marker) }
    }

    private fun stopRecordingAndFinish() {
        // Also reached from the screen capture callback while already stopping
        if (isStopping) return
        isStopping = true

        tickerJob?.cancel()
        tickerJob = null

        val finalDuration = if (isPaused) {
            accumulatedMs
        } else if (startClockMs > 0L) {
            accumulatedMs + (SystemClock.elapsedRealtime() - startClockMs)
        } else {
            0L
        }

        val savedFile = activeFile
        val mode = activeMode
        val sourceApp = activeSourceApp
        val bookmarks = RecorderStateHolder.state.value.bookmarks

        releaseAllResources()
        // Recording is over: take the notification, and its buttons, away before saving
        stopForeground(STOP_FOREGROUND_REMOVE)

        val app = application as GrecorderApp
        val exportMedia = app.preferences.settings.value.exportToPublicMedia

        serviceScope.launch {
            var savedId: String? = null
            if (savedFile != null && savedFile.exists() && savedFile.length() > 0L) {
                val timeLabel = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())
                val title = "$sourceApp • $timeLabel"
                val item = app.repository.saveRecordingMetadata(
                    file = savedFile,
                    title = title,
                    mode = mode,
                    sourceAppLabel = sourceApp,
                    durationMs = finalDuration,
                    bookmarks = bookmarks,
                    exportToPublicMedia = exportMedia,
                )
                savedId = item.id
            }
            RecorderStateHolder.update {
                RecorderState(
                    isRecording = false,
                    isPaused = false,
                    elapsedMs = 0L,
                    mode = mode,
                    sourceAppLabel = sourceApp,
                    lastSavedId = savedId,
                )
            }
            RecorderTileService.requestTileUpdate(this@RecorderService)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun releaseAllResources() {
        runCatching { audioMixEngine?.stop() }
        audioMixEngine = null

        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null

        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        runCatching { mediaProjection?.stop() }
        mediaProjection = null

        releaseWakeLock()
        activeFile = null
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Grecorder::BackgroundCapture").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L) // 4h max safety cap
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun updateNotification(elapsedMs: Long) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(
            NOTIFICATION_ID,
            buildNotification(activeSourceApp, activeMode, elapsedMs, isPaused),
        )
    }

    private fun buildNotification(
        sourceAppLabel: String,
        mode: RecordingMode,
        elapsedMs: Long,
        paused: Boolean,
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE)

        val pausePi = PendingIntent.getService(
            this,
            1,
            Intent(this, RecorderService::class.java).apply { action = ACTION_PAUSE_RESUME },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val bookmarkPi = PendingIntent.getService(
            this,
            2,
            Intent(this, RecorderService::class.java).apply { action = ACTION_BOOKMARK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPi = PendingIntent.getService(
            this,
            3,
            Intent(this, RecorderService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val statusPrefix = if (paused) "Paused" else "Recording"
        val title = "$statusPrefix • $sourceAppLabel"
        val subtitle = "${formatDuration(elapsedMs)}  •  ${mode.shortLabel}"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_recorder_notification)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPi)
            .addAction(
                if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                if (paused) "Resume" else "Pause",
                pausePi,
            )
            .addAction(android.R.drawable.ic_input_add, "Mark", bookmarkPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_recording_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.channel_recording_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        releaseAllResources()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "grecorder_active_recording"
        const val NOTIFICATION_ID = 7701

        const val ACTION_START = "com.graphium.recorder.action.START"
        const val ACTION_PAUSE_RESUME = "com.graphium.recorder.action.PAUSE_RESUME"
        const val ACTION_BOOKMARK = "com.graphium.recorder.action.BOOKMARK"
        const val ACTION_STOP = "com.graphium.recorder.action.STOP"

        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_SOURCE_APP = "extra_source_app"
        const val EXTRA_PROJECTION_RESULT_CODE = "extra_projection_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        fun start(
            context: Context,
            mode: RecordingMode,
            sourceAppLabel: String,
            projectionResultCode: Int = Activity.RESULT_CANCELED,
            projectionData: Intent? = null,
        ) {
            val intent = Intent(context, RecorderService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODE, mode.name)
                putExtra(EXTRA_SOURCE_APP, sourceAppLabel)
                putExtra(EXTRA_PROJECTION_RESULT_CODE, projectionResultCode)
                if (projectionData != null) {
                    putExtra(EXTRA_PROJECTION_DATA, projectionData)
                }
            }
            context.startForegroundService(intent)
        }

        fun togglePause(context: Context) {
            context.startService(Intent(context, RecorderService::class.java).apply { action = ACTION_PAUSE_RESUME })
        }

        fun addBookmark(context: Context) {
            context.startService(Intent(context, RecorderService::class.java).apply { action = ACTION_BOOKMARK })
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RecorderService::class.java).apply { action = ACTION_STOP })
        }

        fun formatDuration(ms: Long): String {
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            val h = totalSec / 3600L
            val m = (totalSec % 3600L) / 60L
            val s = totalSec % 60L
            return if (h > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            } else {
                String.format(Locale.US, "%02d:%02d", m, s)
            }
        }
    }
}
