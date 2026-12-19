package com.graphium.recorder.model

import java.io.File

enum class RecordingMode(
    val title: String,
    val shortLabel: String,
    val description: String,
    val requiresMediaProjection: Boolean,
    val isVideo: Boolean = false,
) {
    VOICE_MIC(
        title = "Voice Studio",
        shortLabel = "Voice",
        description = "High-clarity microphone capture for notes, meetings & interviews",
        requiresMediaProjection = false,
    ),
    APP_INTERNAL_AUDIO(
        title = "App Audio",
        shortLabel = "App Audio",
        description = "Clean internal audio from Instagram, YouTube, Spotify & other apps",
        requiresMediaProjection = true,
    ),
    DUAL_MIX_CALL(
        title = "Dual Mix (Mic + App)",
        shortLabel = "Dual Mix",
        description = "Records your mic + internal audio for WhatsApp, Instagram & VoIP calls",
        requiresMediaProjection = true,
    ),
    SCREEN_AND_AUDIO(
        title = "Screen + Audio",
        shortLabel = "Screen",
        description = "Background screen video + audio capture across any app",
        requiresMediaProjection = true,
        isVideo = true,
    ),
}

enum class AudioFormatOption(val label: String, val extension: String, val mimeType: String) {
    M4A_AAC("M4A (AAC)", "m4a", "audio/mp4"),
    WAV_PCM("WAV (Lossless)", "wav", "audio/wav"),
}

enum class QualityPreset(val label: String, val sampleRateHz: Int, val bitRateBps: Int) {
    STANDARD("Standard • 128 kbps", 44_100, 128_000),
    HIGH("High • 192 kbps", 48_000, 192_000),
    STUDIO("Studio • 320 kbps", 48_000, 320_000),
}

data class TargetAppProfile(
    val id: String,
    val name: String,
    val packageName: String?,
    val category: String,
    val recommendedMode: RecordingMode,
    val subtitle: String,
    val accentHex: Long,
)

object DefaultTargetAppProfiles {
    val all: List<TargetAppProfile> = listOf(
        TargetAppProfile(
            id = "whatsapp",
            name = "WhatsApp",
            packageName = "com.whatsapp",
            category = "Calls & Voice Notes",
            recommendedMode = RecordingMode.DUAL_MIX_CALL,
            subtitle = "Dual-mix voice & video calls in background",
            accentHex = 0xFF22C55E,
        ),
        TargetAppProfile(
            id = "whatsapp_business",
            name = "WhatsApp Business",
            packageName = "com.whatsapp.w4b",
            category = "Business Calls",
            recommendedMode = RecordingMode.DUAL_MIX_CALL,
            subtitle = "Dual-mix business calls & audio messages",
            accentHex = 0xFF10B981,
        ),
        TargetAppProfile(
            id = "instagram",
            name = "Instagram",
            packageName = "com.instagram.android",
            category = "Calls, Live & Reels",
            recommendedMode = RecordingMode.DUAL_MIX_CALL,
            subtitle = "Record Instagram audio calls, Live & screen",
            accentHex = 0xFFE11D48,
        ),
        TargetAppProfile(
            id = "telegram",
            name = "Telegram",
            packageName = "org.telegram.messenger",
            category = "Voice Chats & Calls",
            recommendedMode = RecordingMode.DUAL_MIX_CALL,
            subtitle = "Capture Telegram calls & channel audio",
            accentHex = 0xFF0EA5E9,
        ),
        TargetAppProfile(
            id = "signal",
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            category = "Private Calls",
            recommendedMode = RecordingMode.DUAL_MIX_CALL,
            subtitle = "Offline local recording for Signal calls",
            accentHex = 0xFF3B82F6,
        ),
        TargetAppProfile(
            id = "discord",
            name = "Discord",
            packageName = "com.discord",
            category = "Voice Channels",
            recommendedMode = RecordingMode.DUAL_MIX_CALL,
            subtitle = "Record voice rooms with mic + internal mix",
            accentHex = 0xFF6366F1,
        ),
        TargetAppProfile(
            id = "meet",
            name = "Google Meet",
            packageName = "com.google.android.apps.meetings",
            category = "Meetings",
            recommendedMode = RecordingMode.DUAL_MIX_CALL,
            subtitle = "Capture meetings & discussions cleanly",
            accentHex = 0xFF14B8A6,
        ),
        TargetAppProfile(
            id = "zoom",
            name = "Zoom",
            packageName = "us.zoom.videomeetings",
            category = "Meetings",
            recommendedMode = RecordingMode.DUAL_MIX_CALL,
            subtitle = "Record Zoom meetings in background",
            accentHex = 0xFF2563EB,
        ),
        TargetAppProfile(
            id = "any_app",
            name = "Any App (Background)",
            packageName = null,
            category = "Universal Capture",
            recommendedMode = RecordingMode.APP_INTERNAL_AUDIO,
            subtitle = "Capture internal audio or screen from any app",
            accentHex = 0xFFF97316,
        ),
    )
}

data class RecordingBookmark(
    val timestampMs: Long,
    val label: String,
)

data class RecordingItem(
    val id: String,
    val file: File,
    val title: String,
    val mode: RecordingMode,
    val sourceAppLabel: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val createdAtMs: Long,
    val isVideo: Boolean,
    val bookmarks: List<RecordingBookmark> = emptyList(),
)

data class RecorderState(
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val elapsedMs: Long = 0L,
    val mode: RecordingMode = RecordingMode.VOICE_MIC,
    val sourceAppLabel: String = "Voice Studio",
    val amplitudes: List<Float> = List(48) { 0.06f },
    val bookmarks: List<RecordingBookmark> = emptyList(),
    val statusNote: String? = null,
    val errorMessage: String? = null,
    val lastSavedId: String? = null,
)
