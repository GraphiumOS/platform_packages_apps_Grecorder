package com.graphium.recorder.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.graphium.recorder.model.RecordingBookmark
import com.graphium.recorder.model.RecordingItem
import com.graphium.recorder.model.RecordingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingsRepository(private val context: Context) {

    private val _recordings = MutableStateFlow<List<RecordingItem>>(emptyList())
    val recordings: StateFlow<List<RecordingItem>> = _recordings.asStateFlow()

    val recordingsDir: File
        get() = (context.getExternalFilesDir("Recordings") ?: File(context.filesDir, "recordings"))
            .apply { if (!exists()) mkdirs() }

    private fun metaFileFor(mediaFile: File): File = File(mediaFile.parentFile, "${mediaFile.name}.meta.json")

    fun createOutputFile(mode: RecordingMode, sourceAppLabel: String, extension: String): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeSource = sourceAppLabel.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').ifBlank { "Rec" }
        val prefix = when (mode) {
            RecordingMode.VOICE_MIC -> "Voice"
            RecordingMode.APP_INTERNAL_AUDIO -> safeSource
            RecordingMode.DUAL_MIX_CALL -> "${safeSource}_Call"
            RecordingMode.SCREEN_AND_AUDIO -> "${safeSource}_Screen"
        }
        return File(recordingsDir, "${prefix}_$stamp.$extension")
    }

    suspend fun saveRecordingMetadata(
        file: File,
        title: String,
        mode: RecordingMode,
        sourceAppLabel: String,
        durationMs: Long,
        bookmarks: List<RecordingBookmark>,
        exportToPublicMedia: Boolean,
    ): RecordingItem = withContext(Dispatchers.IO) {
        val json = JSONObject().apply {
            put("title", title)
            put("mode", mode.name)
            put("sourceAppLabel", sourceAppLabel)
            put("durationMs", durationMs)
            put("createdAtMs", file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis())
            put("isVideo", mode.isVideo || file.extension.equals("mp4", true))
            val bmArray = JSONArray()
            bookmarks.forEach { bm ->
                bmArray.put(JSONObject().apply {
                    put("timestampMs", bm.timestampMs)
                    put("label", bm.label)
                })
            }
            put("bookmarks", bmArray)
        }
        runCatching { metaFileFor(file).writeText(json.toString()) }

        if (exportToPublicMedia) {
            runCatching { exportToMediaStore(file, mode.isVideo || file.extension.equals("mp4", true)) }
        }

        val item = buildItem(file)
        refresh()
        item
    }

    private fun exportToMediaStore(file: File, isVideo: Boolean) {
        if (!file.exists() || file.length() <= 0L) return
        val resolver = context.contentResolver
        val mime = when (file.extension.lowercase(Locale.ROOT)) {
            "mp4" -> "video/mp4"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            else -> if (isVideo) "video/mp4" else "audio/mp4"
        }
        val collection = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val relativeDir = if (isVideo) {
            "${Environment.DIRECTORY_MOVIES}/Grecorder"
        } else {
            "${Environment.DIRECTORY_MUSIC}/Grecorder"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return
        resolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val allowedExt = setOf("m4a", "wav", "mp4", "ogg", "aac", "3gp")
        val files = recordingsDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".meta.json") && it.extension.lowercase(Locale.ROOT) in allowedExt && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        _recordings.value = files.map(::buildItem)
    }

    private fun buildItem(file: File): RecordingItem {
        val meta = metaFileFor(file)
        var title = file.nameWithoutExtension.replace('_', ' ')
        var mode = if (file.extension.equals("mp4", true)) RecordingMode.SCREEN_AND_AUDIO else RecordingMode.VOICE_MIC
        var sourceApp = if (mode.isVideo) "Screen" else "Voice Studio"
        var durationMs = 0L
        var createdAtMs = file.lastModified()
        var isVideo = file.extension.equals("mp4", true)
        val bookmarks = mutableListOf<RecordingBookmark>()

        if (meta.exists()) {
            runCatching {
                val obj = JSONObject(meta.readText())
                title = obj.optString("title", title).ifBlank { title }
                mode = runCatching { RecordingMode.valueOf(obj.optString("mode", mode.name)) }.getOrDefault(mode)
                sourceApp = obj.optString("sourceAppLabel", sourceApp).ifBlank { sourceApp }
                durationMs = obj.optLong("durationMs", 0L)
                createdAtMs = obj.optLong("createdAtMs", createdAtMs)
                isVideo = obj.optBoolean("isVideo", isVideo)
                val bmArray = obj.optJSONArray("bookmarks")
                if (bmArray != null) {
                    for (i in 0 until bmArray.length()) {
                        val b = bmArray.optJSONObject(i) ?: continue
                        bookmarks += RecordingBookmark(
                            timestampMs = b.optLong("timestampMs", 0L),
                            label = b.optString("label", "Marker ${i + 1}"),
                        )
                    }
                }
            }
        }

        if (durationMs <= 0L) {
            durationMs = probeDurationMs(file)
        }

        return RecordingItem(
            id = file.absolutePath,
            file = file,
            title = title,
            mode = mode,
            sourceAppLabel = sourceApp,
            durationMs = durationMs,
            sizeBytes = file.length(),
            createdAtMs = createdAtMs,
            isVideo = isVideo,
            bookmarks = bookmarks,
        )
    }

    private fun probeDurationMs(file: File): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { mmr.release() }
        }
    }

    suspend fun rename(item: RecordingItem, newTitle: String) = withContext(Dispatchers.IO) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return@withContext
        val meta = metaFileFor(item.file)
        val obj = if (meta.exists()) runCatching { JSONObject(meta.readText()) }.getOrElse { JSONObject() } else JSONObject()
        obj.put("title", trimmed)
        obj.put("mode", item.mode.name)
        obj.put("sourceAppLabel", item.sourceAppLabel)
        obj.put("durationMs", item.durationMs)
        obj.put("createdAtMs", item.createdAtMs)
        obj.put("isVideo", item.isVideo)
        runCatching { meta.writeText(obj.toString()) }
        refresh()
    }

    suspend fun delete(item: RecordingItem) = withContext(Dispatchers.IO) {
        runCatching { item.file.delete() }
        runCatching { metaFileFor(item.file).delete() }
        refresh()
    }

    fun shareUriFor(item: RecordingItem): Uri =
        FileProvider.getUriForFile(context, "com.graphium.recorder.fileprovider", item.file)
}
