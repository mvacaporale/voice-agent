package com.voiceagent

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Audio player for playing MP3 responses from the voice agent.
 * Supports interruption for barge-in functionality.
 */
class AudioPlayer(private val context: Context) {

    companion object {
        private const val TAG = "AudioPlayer"
    }

    private var mediaPlayer: MediaPlayer? = null
    private var onPlaybackComplete: (() -> Unit)? = null
    private var wasInterrupted = false

    /**
     * Play base64-encoded audio data (MP3 format).
     */
    suspend fun playBase64Audio(base64Audio: String) {
        withContext(Dispatchers.IO) {
            try {
                // Decode base64 to bytes
                val audioBytes = Base64.decode(base64Audio, Base64.DEFAULT)

                // Write to temporary file (MediaPlayer needs a file or URL)
                val tempFile = File(context.cacheDir, "response_audio.mp3")
                FileOutputStream(tempFile).use { it.write(audioBytes) }

                // Play the audio
                playFile(tempFile)

            } catch (e: Exception) {
                Log.e(TAG, "Error playing audio", e)
                throw e
            }
        }
    }

    /**
     * Play audio from a file.
     */
    private suspend fun playFile(file: File) = suspendCancellableCoroutine { continuation ->
        try {
            stop() // Stop any current playback
            wasInterrupted = false

            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )

                setDataSource(file.absolutePath)

                setOnPreparedListener {
                    Log.d(TAG, "Playback starting")
                    start()
                }

                setOnCompletionListener {
                    Log.d(TAG, "Playback complete (interrupted=$wasInterrupted)")
                    release()
                    mediaPlayer = null
                    if (!wasInterrupted) {
                        onPlaybackComplete?.invoke()
                    }
                    continuation.resume(Unit)
                }

                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "Playback error: what=$what, extra=$extra")
                    release()
                    mediaPlayer = null
                    continuation.resumeWithException(
                        RuntimeException("MediaPlayer error: what=$what, extra=$extra")
                    )
                    true
                }

                prepareAsync()
            }

            continuation.invokeOnCancellation {
                stop()
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error setting up MediaPlayer", e)
            continuation.resumeWithException(e)
        }
    }

    /**
     * Stop current playback.
     */
    fun stop() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) {
                    it.stop()
                }
                it.release()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping playback", e)
        }
        mediaPlayer = null
    }

    /**
     * Interrupt current playback (for barge-in).
     * This stops playback but does NOT trigger the onPlaybackComplete callback,
     * allowing the conversation to transition to recording state instead.
     */
    fun interrupt() {
        if (isPlaying()) {
            Log.d(TAG, "Interrupting playback (barge-in)")
            wasInterrupted = true
            stop()
        }
    }

    /**
     * Check if currently playing.
     */
    fun isPlaying(): Boolean {
        return try {
            mediaPlayer?.isPlaying == true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Set callback for playback completion.
     */
    fun setOnPlaybackCompleteListener(listener: () -> Unit) {
        onPlaybackComplete = listener
    }

    /**
     * Release resources.
     */
    fun release() {
        stop()
        onPlaybackComplete = null
    }
}
