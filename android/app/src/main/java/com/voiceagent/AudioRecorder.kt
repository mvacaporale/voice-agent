package com.voiceagent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.io.ByteArrayOutputStream
import kotlin.coroutines.coroutineContext

/**
 * Audio recorder using Android's AudioRecord API.
 * Records LINEAR16 audio at 16kHz mono, suitable for Google Speech-to-Text.
 */
class AudioRecorder(private val context: Context) {

    companion object {
        private const val TAG = "AudioRecorder"
    }

    private var audioRecord: AudioRecord? = null
    private var bufferSize: Int = 0

    /**
     * Check if microphone permission is granted.
     */
    fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Start recording and collect all audio until stopped.
     * Returns the complete audio data as a ByteArray.
     */
    suspend fun recordUntilStopped(): Flow<ByteArray> = flow {
        if (!hasPermission()) {
            throw SecurityException("Microphone permission not granted")
        }

        bufferSize = AudioRecord.getMinBufferSize(
            Config.SAMPLE_RATE,
            Config.CHANNEL_CONFIG,
            Config.AUDIO_FORMAT
        )

        if (bufferSize == AudioRecord.ERROR || bufferSize == AudioRecord.ERROR_BAD_VALUE) {
            throw IllegalStateException("Invalid buffer size: $bufferSize")
        }

        // Use larger buffer for smoother recording
        bufferSize = bufferSize.coerceAtLeast(4096)

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            Config.SAMPLE_RATE,
            Config.CHANNEL_CONFIG,
            Config.AUDIO_FORMAT,
            bufferSize * 2
        )

        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord?.release()
            audioRecord = null
            throw IllegalStateException("AudioRecord failed to initialize")
        }

        val outputStream = ByteArrayOutputStream()
        val buffer = ByteArray(bufferSize)

        try {
            audioRecord?.startRecording()
            Log.d(TAG, "Recording started")

            while (coroutineContext.isActive && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val readBytes = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                if (readBytes > 0) {
                    outputStream.write(buffer, 0, readBytes)
                }
            }

            // Emit the complete recording
            emit(outputStream.toByteArray())
            Log.d(TAG, "Recording complete: ${outputStream.size()} bytes")

        } finally {
            stopRecording()
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Stream audio chunks in real-time.
     * Each chunk is emitted as it's recorded.
     */
    suspend fun streamAudioChunks(): Flow<ByteArray> = flow {
        if (!hasPermission()) {
            throw SecurityException("Microphone permission not granted")
        }

        bufferSize = AudioRecord.getMinBufferSize(
            Config.SAMPLE_RATE,
            Config.CHANNEL_CONFIG,
            Config.AUDIO_FORMAT
        ).coerceAtLeast(4096)

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            Config.SAMPLE_RATE,
            Config.CHANNEL_CONFIG,
            Config.AUDIO_FORMAT,
            bufferSize * 2
        )

        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord?.release()
            audioRecord = null
            throw IllegalStateException("AudioRecord failed to initialize")
        }

        val buffer = ByteArray(bufferSize)

        try {
            audioRecord?.startRecording()
            Log.d(TAG, "Streaming started")

            while (coroutineContext.isActive && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val readBytes = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                if (readBytes > 0) {
                    emit(buffer.copyOf(readBytes))
                }
            }

        } finally {
            stopRecording()
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Stop the current recording.
     */
    fun stopRecording() {
        try {
            audioRecord?.stop()
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping recording", e)
        }

        try {
            audioRecord?.release()
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing AudioRecord", e)
        }

        audioRecord = null
        Log.d(TAG, "Recording stopped")
    }

    /**
     * Check if currently recording.
     */
    fun isRecording(): Boolean {
        return audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING
    }
}

/**
 * Extension to convert audio bytes to base64.
 */
fun ByteArray.toBase64(): String {
    return Base64.encodeToString(this, Base64.NO_WRAP)
}
