package com.graphium.recorder.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.media.audiopolicy.AudioMix
import android.media.audiopolicy.AudioMixingRule
import android.media.audiopolicy.AudioPolicy
import android.media.projection.MediaProjection
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Dual-source PCM audio capture engine supporting:
 * 1. Privileged VoIP & App Audio Loopback via AOSP [AudioPolicy] (`ROUTE_FLAG_LOOP_BACK_RENDER` +
 *    `USAGE_VOICE_COMMUNICATION` + `allowPrivilegedPlaybackCapture(true)`). Requires no
 *    MediaProjection dialog and captures both WhatsApp/Instagram/Telegram/Signal/Discord/Meet/Zoom
 *    call downlink audio AND general media playback even when apps restrict third-party capture.
 * 2. Simultaneous Microphone capture (concurrent with active VoIP calls via
 *    `BYPASS_CONCURRENT_RECORD_AUDIO_RESTRICTION`) mixed in real time with the downlink stream.
 * 3. Automatic fallback to [AudioPlaybackCaptureConfiguration] (MediaProjection) if privileged
 *    AudioPolicy permissions are not present.
 * 4. Studio WAV Microphone capture when neither policy nor projection is requested.
 */
class AudioMixRecorderEngine(
    private val context: Context,
    private val outputFile: File,
    requestedSampleRateHz: Int,
    private val usePrivilegedVoipCapture: Boolean,
    private val mediaProjection: MediaProjection?,
    private val includeMicrophone: Boolean,
    private val enableNoiseSuppression: Boolean,
    private val enableAutoGain: Boolean,
    private val onAmplitude: (Float) -> Unit,
) {
    // AOSP AudioMix.canBeUsedForPrivilegedMediaCapture enforces <= 16000 Hz mono PCM_16BIT
    // when allowPrivilegedPlaybackCapture(true) is enabled (HD Voice wideband quality).
    private val effectiveSampleRateHz: Int =
        if (usePrivilegedVoipCapture) PRIVILEGED_CAPTURE_SAMPLE_RATE else requestedSampleRateHz

    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private var workerThread: Thread? = null

    private var audioManager: AudioManager? = null
    private var registeredPolicy: AudioPolicy? = null
    private var internalRecord: AudioRecord? = null
    private var micRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var autoGainControl: AutomaticGainControl? = null

    var activeCaptureBackend: String = "Microphone"
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        val channelMaskIn = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(effectiveSampleRateHz, channelMaskIn, encoding)
            .coerceAtLeast(effectiveSampleRateHz / 5)
        val bufferBytes = minBuf * 2

        val recordFormat = AudioFormat.Builder()
            .setEncoding(encoding)
            .setSampleRate(effectiveSampleRateHz)
            .setChannelMask(channelMaskIn)
            .build()

        // 1. Try Privileged AudioPolicy Loopback (captures WhatsApp/Instagram/Telegram/VoIP calls + app audio!)
        if (usePrivilegedVoipCapture && hasPrivilegedVoipPermissions(context)) {
            try {
                val mgr = context.getSystemService(AudioManager::class.java)
                audioManager = mgr
                val mixingRule = AudioMixingRule.Builder()
                    .addRule(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build(),
                        AudioMixingRule.RULE_MATCH_ATTRIBUTE_USAGE,
                    )
                    .addRule(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING).build(),
                        AudioMixingRule.RULE_MATCH_ATTRIBUTE_USAGE,
                    )
                    .addRule(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build(),
                        AudioMixingRule.RULE_MATCH_ATTRIBUTE_USAGE,
                    )
                    .addRule(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build(),
                        AudioMixingRule.RULE_MATCH_ATTRIBUTE_USAGE,
                    )
                    .addRule(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_UNKNOWN).build(),
                        AudioMixingRule.RULE_MATCH_ATTRIBUTE_USAGE,
                    )
                    .allowPrivilegedPlaybackCapture(true)
                    .build()

                val mixFormat = AudioFormat.Builder()
                    .setEncoding(encoding)
                    .setSampleRate(PRIVILEGED_CAPTURE_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()

                val mix = AudioMix.Builder(mixingRule)
                    .setFormat(mixFormat)
                    .setRouteFlags(AudioMix.ROUTE_FLAG_LOOP_BACK or AudioMix.ROUTE_FLAG_RENDER)
                    .build()

                val policy = AudioPolicy.Builder(context)
                    .addMix(mix)
                    .build()

                val regResult = mgr.registerAudioPolicy(policy)
                if (regResult == AudioManager.SUCCESS) {
                    val sink = policy.createAudioRecordSink(mix)
                    if (sink != null && sink.state == AudioRecord.STATE_INITIALIZED) {
                        registeredPolicy = policy
                        internalRecord = sink
                        activeCaptureBackend = "Privileged VoIP & App Audio"
                        Log.i(TAG, "Privileged AudioPolicy VoIP loopback active at ${PRIVILEGED_CAPTURE_SAMPLE_RATE}Hz")
                    } else {
                        Log.w(TAG, "createAudioRecordSink returned uninitialized AudioRecord")
                        runCatching { mgr.unregisterAudioPolicyAsync(policy) }
                    }
                } else {
                    Log.w(TAG, "registerAudioPolicy failed with code=$regResult")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Privileged AudioPolicy unavailable, trying fallback", t)
                unregisterPolicyIfNeeded()
            }
        }

        // 2. Fallback: MediaProjection AudioPlaybackCaptureConfiguration (if privileged policy wasn't attached)
        if (internalRecord == null && mediaProjection != null) {
            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .addMatchingUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            internalRecord = AudioRecord.Builder()
                .setAudioFormat(recordFormat)
                .setBufferSizeInBytes(bufferBytes)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
            activeCaptureBackend = "MediaProjection App Audio"
        }

        // 3. Local Microphone capture (concurrent with VoIP calls via BYPASS_CONCURRENT_RECORD_AUDIO_RESTRICTION)
        if (includeMicrophone) {
            val sourcesToTry = if (internalRecord != null) {
                // VOICE_COMMUNICATION shares acoustic echo cancellation with active VoIP calls; fallback to MIC
                listOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC)
            } else {
                listOf(MediaRecorder.AudioSource.MIC)
            }

            for (src in sourcesToTry) {
                val candidate = runCatching {
                    AudioRecord.Builder()
                        .setAudioSource(src)
                        .setAudioFormat(recordFormat)
                        .setBufferSizeInBytes(bufferBytes)
                        .build()
                }.getOrNull()
                if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                    micRecord = candidate
                    break
                } else {
                    runCatching { candidate?.release() }
                }
            }

            micRecord?.let { rec ->
                if (enableNoiseSuppression && NoiseSuppressor.isAvailable()) {
                    noiseSuppressor = runCatching {
                        NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
                    }.getOrNull()
                }
                if (enableAutoGain && AutomaticGainControl.isAvailable()) {
                    autoGainControl = runCatching {
                        AutomaticGainControl.create(rec.audioSessionId)?.apply { enabled = true }
                    }.getOrNull()
                }
            }
        }

        if (internalRecord == null && micRecord == null) {
            unregisterPolicyIfNeeded()
            throw IllegalStateException("Could not open any audio capture stream.")
        }

        if (internalRecord != null && micRecord != null) {
            activeCaptureBackend = "$activeCaptureBackend + Mic"
        }

        running.set(true)
        paused.set(false)

        workerThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            runCaptureLoop(bufferBytes / 2)
        }, "GrecorderPcmMix").apply { start() }
    }

    fun setPaused(isPaused: Boolean) {
        paused.set(isPaused)
    }

    fun stop() {
        running.set(false)
        runCatching { workerThread?.join(2_000L) }
        workerThread = null
        releaseRecords()
    }

    private fun runCaptureLoop(chunkShorts: Int) {
        val raf = RandomAccessFile(outputFile, "rw")
        var totalDataBytes = 0L
        try {
            raf.setLength(0L)
            raf.write(ByteArray(44))

            runCatching { internalRecord?.startRecording() }
            runCatching { micRecord?.startRecording() }

            val frameSize = chunkShorts.coerceIn(320, 2048)
            val internalBuf = ShortArray(frameSize)
            val micBuf = ShortArray(frameSize)
            val mixedBuf = ShortArray(frameSize)
            val byteBuf = ByteArray(frameSize * 2)

            while (running.get()) {
                val intRead = if (internalRecord != null) {
                    internalRecord!!.read(internalBuf, 0, frameSize, AudioRecord.READ_NON_BLOCKING)
                        .coerceAtLeast(0)
                } else 0

                val micRead = if (micRecord != null) {
                    micRecord!!.read(micBuf, 0, frameSize)
                        .coerceAtLeast(0)
                } else 0

                // If only internalRecord is active (no mic), do a blocking read so the loop doesn't spin
                val effectiveIntRead = if (micRecord == null && internalRecord != null) {
                    if (intRead > 0) intRead else internalRecord!!.read(internalBuf, 0, frameSize).coerceAtLeast(0)
                } else {
                    intRead
                }

                if (paused.get()) {
                    onAmplitude(0.04f)
                    continue
                }

                val count = maxOf(effectiveIntRead, micRead)
                if (count <= 0) {
                    Thread.sleep(8L)
                    continue
                }

                var sumSq = 0.0
                for (i in 0 until count) {
                    val sample: Int = when {
                        effectiveIntRead > 0 && micRead > 0 -> {
                            val remote = if (i < effectiveIntRead) internalBuf[i].toInt() else 0
                            val local = if (i < micRead) micBuf[i].toInt() else 0
                            // Boost remote VoIP downlink slightly & soft-limit combined dual mix
                            ((remote * 11 / 10) + local).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        }
                        effectiveIntRead > 0 -> internalBuf[i].toInt()
                        else -> micBuf[i].toInt()
                    }
                    mixedBuf[i] = sample.toShort()
                    sumSq += (sample.toDouble() * sample.toDouble())
                }

                val rms = sqrt(sumSq / count) / 32768.0
                val normalized = (rms * 4.0).toFloat().coerceIn(0.05f, 1f)
                onAmplitude(normalized)

                var bIdx = 0
                for (i in 0 until count) {
                    val s = mixedBuf[i].toInt()
                    byteBuf[bIdx++] = (s and 0xFF).toByte()
                    byteBuf[bIdx++] = ((s ushr 8) and 0xFF).toByte()
                }
                raf.write(byteBuf, 0, count * 2)
                totalDataBytes += count * 2L
            }

            writeWavHeader(raf, totalDataBytes, effectiveSampleRateHz, channels = 1, bitsPerSample = 16)
        } catch (t: Throwable) {
            Log.w(TAG, "Capture loop interrupted", t)
            runCatching { writeWavHeader(raf, totalDataBytes, effectiveSampleRateHz, channels = 1, bitsPerSample = 16) }
        } finally {
            runCatching { raf.close() }
            releaseRecords()
        }
    }

    private fun writeWavHeader(
        raf: RandomAccessFile,
        dataSize: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt((36L + dataSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }.array()
        raf.seek(0L)
        raf.write(header)
    }

    private fun releaseRecords() {
        runCatching { noiseSuppressor?.release() }
        runCatching { autoGainControl?.release() }
        noiseSuppressor = null
        autoGainControl = null

        runCatching { internalRecord?.stop() }
        runCatching { internalRecord?.release() }
        internalRecord = null

        runCatching { micRecord?.stop() }
        runCatching { micRecord?.release() }
        micRecord = null

        unregisterPolicyIfNeeded()
    }

    private fun unregisterPolicyIfNeeded() {
        val policy = registeredPolicy ?: return
        registeredPolicy = null
        runCatching { audioManager?.unregisterAudioPolicyAsync(policy) }
    }

    companion object {
        private const val TAG = "GrecorderAudioMix"
        const val PRIVILEGED_CAPTURE_SAMPLE_RATE = 16_000

        fun hasPrivilegedVoipPermissions(context: Context): Boolean {
            val hasVoiceComm = ContextCompat.checkSelfPermission(
                context,
                "android.permission.CAPTURE_VOICE_COMMUNICATION_OUTPUT",
            ) == PackageManager.PERMISSION_GRANTED
            val hasRouting = ContextCompat.checkSelfPermission(
                context,
                "android.permission.MODIFY_AUDIO_ROUTING",
            ) == PackageManager.PERMISSION_GRANTED
            val hasAudioOut = ContextCompat.checkSelfPermission(
                context,
                "android.permission.CAPTURE_AUDIO_OUTPUT",
            ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                context,
                "android.permission.CAPTURE_MEDIA_OUTPUT",
            ) == PackageManager.PERMISSION_GRANTED
            return hasVoiceComm && hasRouting && hasAudioOut
        }
    }
}
