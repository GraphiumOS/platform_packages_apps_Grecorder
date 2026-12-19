package com.graphium.recorder.service

import android.Manifest
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.graphium.recorder.MainActivity
import com.graphium.recorder.model.RecordingMode

/**
 * Quick Settings Tile so users can start/stop background recording with one tap while inside
 * WhatsApp, Instagram, Telegram, or any other app.
 */
class RecorderTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val state = RecorderStateHolder.state.value
        if (state.isRecording) {
            RecorderService.stop(this)
            syncTile()
            return
        }

        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        if (hasMic) {
            val am = getSystemService(AudioManager::class.java)
            val inVoipCall = am?.mode == AudioManager.MODE_IN_COMMUNICATION
            val canPrivVoip = AudioMixRecorderEngine.hasPrivilegedVoipPermissions(this)
            val mode = if (canPrivVoip) RecordingMode.DUAL_MIX_CALL else RecordingMode.VOICE_MIC
            val label = when {
                inVoipCall && canPrivVoip -> "App Call (VoIP)"
                canPrivVoip -> "Dual Mix"
                else -> "Quick Record"
            }
            RecorderService.start(
                context = this,
                mode = mode,
                sourceAppLabel = label,
            )
            syncTile()
        } else {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            startActivityAndCollapse(pi)
        }
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val state = RecorderStateHolder.state.value
        if (state.isRecording) {
            tile.state = Tile.STATE_ACTIVE
            tile.label = "Recording"
            tile.subtitle = state.sourceAppLabel
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.label = "Recorder"
            tile.subtitle = "Tap to record"
        }
        tile.updateTile()
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, RecorderTileService::class.java))
            }
        }
    }
}
