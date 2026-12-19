package com.graphium.recorder.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.graphium.recorder.MainActivity
import com.graphium.recorder.R
import com.graphium.recorder.model.RecordingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Optional lightweight background monitor that detects when any VoIP app
 * (WhatsApp, Instagram, Telegram, Signal, Discord, Meet, Zoom, etc.) enters
 * [AudioManager.MODE_IN_COMMUNICATION] and automatically starts & stops
 * privileged dual-mix call recording without requiring user prompts.
 */
class VoipCallMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var audioManager: AudioManager? = null
    private var autoStartedByMonitor = false
    private var stopDebounceJob: Job? = null

    private val modeListener = AudioManager.OnModeChangedListener { mode ->
        handleAudioModeChanged(mode)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        startForeground(
            NOTIFICATION_ID,
            buildMonitorNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )

        audioManager = getSystemService(AudioManager::class.java)?.also { am ->
            am.addOnModeChangedListener(mainExecutor, modeListener)
            // Check immediately in case a WhatsApp/Instagram call is already active
            handleAudioModeChanged(am.mode)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_MONITOR) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun handleAudioModeChanged(mode: Int) {
        if (mode == AudioManager.MODE_IN_COMMUNICATION) {
            stopDebounceJob?.cancel()
            stopDebounceJob = null
            if (!RecorderStateHolder.state.value.isRecording &&
                AudioMixRecorderEngine.hasPrivilegedVoipPermissions(this)
            ) {
                autoStartedByMonitor = true
                RecorderService.start(
                    context = this,
                    mode = RecordingMode.DUAL_MIX_CALL,
                    sourceAppLabel = "App Call (VoIP)",
                )
            }
        } else if (autoStartedByMonitor && mode == AudioManager.MODE_NORMAL) {
            stopDebounceJob?.cancel()
            stopDebounceJob = scope.launch {
                // Brief debounce so short audio-route switches don't cut a call recording
                delay(1_800L)
                if (audioManager?.mode != AudioManager.MODE_IN_COMMUNICATION &&
                    autoStartedByMonitor &&
                    RecorderStateHolder.state.value.isRecording
                ) {
                    autoStartedByMonitor = false
                    RecorderService.stop(this@VoipCallMonitorService)
                }
            }
        }
    }

    private fun buildMonitorNotification(): Notification {
        val openPi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE,
        )
        val disablePi = PendingIntent.getService(
            this,
            1,
            Intent(this, VoipCallMonitorService::class.java).apply { action = ACTION_STOP_MONITOR },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_recorder_notification)
            .setContentTitle("Auto-Record App Calls Ready")
            .setContentText("Watching for WhatsApp, Instagram & VoIP calls")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Turn Off", disablePi)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                "App Call Auto-Recorder",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "Detects active WhatsApp, Instagram & VoIP calls for automatic recording"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        stopDebounceJob?.cancel()
        runCatching { audioManager?.removeOnModeChangedListener(modeListener) }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "grecorder_voip_monitor"
        private const val NOTIFICATION_ID = 7702
        const val ACTION_STOP_MONITOR = "com.graphium.recorder.action.STOP_VOIP_MONITOR"

        fun setEnabled(context: Context, enabled: Boolean) {
            if (enabled) {
                context.startForegroundService(Intent(context, VoipCallMonitorService::class.java))
            } else {
                context.stopService(Intent(context, VoipCallMonitorService::class.java))
            }
        }
    }
}
