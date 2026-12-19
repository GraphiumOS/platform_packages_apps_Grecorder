package com.graphium.recorder.data

import android.content.Context
import android.content.SharedPreferences
import com.graphium.recorder.model.AudioFormatOption
import com.graphium.recorder.model.QualityPreset
import com.graphium.recorder.model.RecordingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RecorderSettings(
    val defaultMode: RecordingMode = RecordingMode.VOICE_MIC,
    val audioFormat: AudioFormatOption = AudioFormatOption.M4A_AAC,
    val qualityPreset: QualityPreset = QualityPreset.HIGH,
    val noiseSuppression: Boolean = true,
    val autoGainControl: Boolean = true,
    val exportToPublicMedia: Boolean = true,
    val keepScreenOnWhileRecording: Boolean = false,
    val autoRecordVoipCalls: Boolean = false,
)

class RecorderPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("grecorder_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<RecorderSettings> = _settings.asStateFlow()

    private fun readSettings(): RecorderSettings {
        val modeName = prefs.getString(KEY_DEFAULT_MODE, RecordingMode.VOICE_MIC.name)
        val formatName = prefs.getString(KEY_AUDIO_FORMAT, AudioFormatOption.M4A_AAC.name)
        val qualityName = prefs.getString(KEY_QUALITY, QualityPreset.HIGH.name)
        return RecorderSettings(
            defaultMode = runCatching { RecordingMode.valueOf(modeName.orEmpty()) }
                .getOrDefault(RecordingMode.VOICE_MIC),
            audioFormat = runCatching { AudioFormatOption.valueOf(formatName.orEmpty()) }
                .getOrDefault(AudioFormatOption.M4A_AAC),
            qualityPreset = runCatching { QualityPreset.valueOf(qualityName.orEmpty()) }
                .getOrDefault(QualityPreset.HIGH),
            noiseSuppression = prefs.getBoolean(KEY_NOISE_SUPPRESSION, true),
            autoGainControl = prefs.getBoolean(KEY_AUTO_GAIN, true),
            exportToPublicMedia = prefs.getBoolean(KEY_EXPORT_MEDIA, true),
            keepScreenOnWhileRecording = prefs.getBoolean(KEY_KEEP_SCREEN_ON, false),
            autoRecordVoipCalls = prefs.getBoolean(KEY_AUTO_RECORD_VOIP, false),
        )
    }

    fun update(transform: (RecorderSettings) -> RecorderSettings) {
        val updated = transform(_settings.value)
        prefs.edit()
            .putString(KEY_DEFAULT_MODE, updated.defaultMode.name)
            .putString(KEY_AUDIO_FORMAT, updated.audioFormat.name)
            .putString(KEY_QUALITY, updated.qualityPreset.name)
            .putBoolean(KEY_NOISE_SUPPRESSION, updated.noiseSuppression)
            .putBoolean(KEY_AUTO_GAIN, updated.autoGainControl)
            .putBoolean(KEY_EXPORT_MEDIA, updated.exportToPublicMedia)
            .putBoolean(KEY_KEEP_SCREEN_ON, updated.keepScreenOnWhileRecording)
            .putBoolean(KEY_AUTO_RECORD_VOIP, updated.autoRecordVoipCalls)
            .apply()
        _settings.value = updated
    }

    companion object {
        private const val KEY_DEFAULT_MODE = "default_mode"
        private const val KEY_AUDIO_FORMAT = "audio_format"
        private const val KEY_QUALITY = "quality"
        private const val KEY_NOISE_SUPPRESSION = "noise_suppression"
        private const val KEY_AUTO_GAIN = "auto_gain"
        private const val KEY_EXPORT_MEDIA = "export_media"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_AUTO_RECORD_VOIP = "auto_record_voip_calls"
    }
}
