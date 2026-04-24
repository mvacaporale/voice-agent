package com.voiceagent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * Foreground service for audio recording with hands-free VAD support.
 *
 * This service allows the app to continue recording audio even when:
 * - The screen is locked
 * - The app is in the background
 * - The device is in Doze mode
 *
 * Supports two modes:
 * - Push-to-talk: Manual start/stop recording (legacy)
 * - Hands-free: VAD-based automatic speech detection
 */
class VoiceForegroundService : Service() {

    companion object {
        private const val TAG = "VoiceForegroundService"

        // Idle timeout for hands-free mode (5 minutes)
        private const val IDLE_TIMEOUT_MS = 5 * 60 * 1000L

        const val ACTION_START_RECORDING = "com.voiceagent.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.voiceagent.STOP_RECORDING"
        const val ACTION_START_HANDS_FREE = "com.voiceagent.START_HANDS_FREE"
        const val ACTION_STOP_HANDS_FREE = "com.voiceagent.STOP_HANDS_FREE"
        const val ACTION_STOP_SERVICE = "com.voiceagent.STOP_SERVICE"

        fun startRecording(context: Context) {
            val intent = Intent(context, VoiceForegroundService::class.java).apply {
                action = ACTION_START_RECORDING
            }
            context.startForegroundService(intent)
        }

        fun stopRecording(context: Context) {
            val intent = Intent(context, VoiceForegroundService::class.java).apply {
                action = ACTION_STOP_RECORDING
            }
            context.startService(intent)
        }

        fun startHandsFree(context: Context) {
            val intent = Intent(context, VoiceForegroundService::class.java).apply {
                action = ACTION_START_HANDS_FREE
            }
            context.startForegroundService(intent)
        }

        fun stopHandsFree(context: Context) {
            val intent = Intent(context, VoiceForegroundService::class.java).apply {
                action = ACTION_STOP_HANDS_FREE
            }
            context.startService(intent)
        }

        fun stopService(context: Context) {
            val intent = Intent(context, VoiceForegroundService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            context.startService(intent)
        }
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private lateinit var audioRecorder: AudioRecorder
    private var recordingJob: Job? = null
    private var handsFreeJob: Job? = null
    private var idleTimeoutJob: Job? = null

    // VAD for hands-free mode
    private val vad = VoiceActivityDetector()

    // State machine for hands-free conversation
    val stateMachine = ConversationStateMachine()

    // Legacy push-to-talk state
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    // Legacy audio data output (for push-to-talk)
    private val _audioData = MutableStateFlow<ByteArray?>(null)
    val audioData: StateFlow<ByteArray?> = _audioData.asStateFlow()

    // Hands-free mode state
    private val _isHandsFreeActive = MutableStateFlow(false)
    val isHandsFreeActive: StateFlow<Boolean> = _isHandsFreeActive.asStateFlow()

    // Complete utterances emitted when VAD detects speech end
    private val _utterances = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1)
    val utterances: SharedFlow<ByteArray> = _utterances.asSharedFlow()

    // Barge-in event (speech detected during playback)
    private val _bargeInDetected = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val bargeInDetected: SharedFlow<Unit> = _bargeInDetected.asSharedFlow()

    inner class LocalBinder : Binder() {
        fun getService(): VoiceForegroundService = this@VoiceForegroundService
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service created")

        createNotificationChannel()
        audioRecorder = AudioRecorder(this)
    }

    override fun onBind(intent: Intent): IBinder {
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand: ${intent?.action}")

        when (intent?.action) {
            ACTION_START_RECORDING -> {
                startForegroundWithNotification(isHandsFree = false)
                startRecording()
            }
            ACTION_STOP_RECORDING -> {
                stopRecording()
            }
            ACTION_START_HANDS_FREE -> {
                startForegroundWithNotification(isHandsFree = true)
                startHandsFreeMode()
            }
            ACTION_STOP_HANDS_FREE -> {
                stopHandsFreeMode()
            }
            ACTION_STOP_SERVICE -> {
                stopRecording()
                stopHandsFreeMode()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun startForegroundWithNotification(isHandsFree: Boolean) {
        val notification = createNotification(isHandsFree)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                Config.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(Config.NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            Config.NOTIFICATION_CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }

        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }

    private fun createNotification(isHandsFree: Boolean): Notification {
        // Intent to open the app
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Intent to stop the service
        val stopIntent = Intent(this, VoiceForegroundService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (isHandsFree) {
            getString(R.string.notification_title_hands_free)
        } else {
            getString(R.string.notification_title)
        }

        val text = if (isHandsFree) {
            getString(R.string.notification_text_hands_free)
        } else {
            getString(R.string.notification_text)
        }

        return NotificationCompat.Builder(this, Config.NOTIFICATION_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_mic)
            .setOngoing(true)
            .setContentIntent(openPendingIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.notification_action_stop),
                stopPendingIntent
            )
            .build()
    }

    // ==================== Push-to-Talk Mode ====================

    private fun startRecording() {
        if (_isRecording.value) {
            Log.d(TAG, "Already recording")
            return
        }

        _audioData.value = null
        _isRecording.value = true

        recordingJob = serviceScope.launch {
            try {
                audioRecorder.recordUntilStopped().collect { data ->
                    Log.d(TAG, "Recording collected: ${data.size} bytes")
                    _audioData.value = data
                }
            } catch (e: Exception) {
                Log.e(TAG, "Recording error", e)
            } finally {
                _isRecording.value = false
            }
        }
    }

    private fun stopRecording() {
        Log.d(TAG, "Stopping recording")
        audioRecorder.stopRecording()
        recordingJob?.cancel()
        recordingJob = null
        _isRecording.value = false
    }

    // ==================== Hands-Free Mode ====================

    private fun startHandsFreeMode() {
        if (_isHandsFreeActive.value) {
            Log.d(TAG, "Hands-free mode already active")
            return
        }

        Log.d(TAG, "Starting hands-free mode")
        _isHandsFreeActive.value = true
        stateMachine.start()
        vad.reset()
        resetIdleTimeout()
        Log.d(TAG, "State machine started, state: ${stateMachine.currentState}")

        handsFreeJob = serviceScope.launch {
            val outputStream = ByteArrayOutputStream()
            var isCapturing = false

            // Set up VAD callback
            vad.setCallback(object : VoiceActivityDetector.Callback {
                override fun onSpeechStart() {
                    Log.d(TAG, "VAD: Speech started")
                    isCapturing = true
                    outputStream.reset()
                    stateMachine.onSpeechDetected()
                    resetIdleTimeout()
                }

                override fun onSpeechEnd() {
                    Log.d(TAG, "VAD: Speech ended, emitting utterance")
                    isCapturing = false
                    val utteranceData = outputStream.toByteArray()
                    outputStream.reset()

                    if (utteranceData.isNotEmpty()) {
                        _utterances.tryEmit(utteranceData)
                        stateMachine.onSpeechEnded()
                    }
                    resetIdleTimeout()
                }
            })

            try {
                Log.d(TAG, "Starting audio streaming for VAD...")
                var frameCount = 0
                // Stream audio chunks through VAD
                audioRecorder.streamAudioChunks().collect { chunk ->
                    frameCount++
                    if (frameCount % 100 == 0) {
                        Log.d(TAG, "Processed $frameCount audio frames, VAD state: ${vad.getState()}, threshold: ${vad.getThreshold()}")
                    }
                    // Process through VAD
                    val isSpeech = vad.processFrame(chunk)

                    // Check for barge-in (speech during playback)
                    if (isSpeech && stateMachine.currentState == ConversationStateMachine.State.SPEAKING) {
                        Log.d(TAG, "Barge-in detected!")
                        stateMachine.onBargeIn()
                        _bargeInDetected.tryEmit(Unit)
                        isCapturing = true
                        outputStream.reset()
                    }

                    // Capture audio when speech is detected
                    if (isCapturing) {
                        outputStream.write(chunk)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Hands-free recording error", e)
            } finally {
                vad.setCallback(null)
            }
        }
    }

    private fun stopHandsFreeMode() {
        if (!_isHandsFreeActive.value) {
            return
        }

        Log.d(TAG, "Stopping hands-free mode")
        audioRecorder.stopRecording()
        handsFreeJob?.cancel()
        handsFreeJob = null
        idleTimeoutJob?.cancel()
        idleTimeoutJob = null
        stateMachine.stop()
        _isHandsFreeActive.value = false

        // Stop foreground if not in push-to-talk mode either
        if (!_isRecording.value) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun resetIdleTimeout() {
        idleTimeoutJob?.cancel()
        idleTimeoutJob = serviceScope.launch {
            delay(IDLE_TIMEOUT_MS)
            Log.d(TAG, "Idle timeout reached, stopping hands-free mode")
            stopHandsFreeMode()
        }
    }

    /**
     * Notify the service that TTS playback has started.
     * Called from MainActivity when response audio starts playing.
     */
    fun onPlaybackStarted() {
        stateMachine.onResponseReceived()
    }

    /**
     * Notify the service that TTS playback has completed.
     * Called from MainActivity when response audio finishes.
     */
    fun onPlaybackCompleted() {
        stateMachine.onPlaybackComplete()
        resetIdleTimeout()
    }

    /**
     * Check if barge-in should be triggered (speech during playback).
     */
    fun checkBargeIn(): Boolean {
        if (stateMachine.currentState == ConversationStateMachine.State.SPEAKING &&
            vad.isSpeechDetected()
        ) {
            stateMachine.onBargeIn()
            return true
        }
        return false
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "Service destroyed")
        stopRecording()
        stopHandsFreeMode()
        serviceScope.cancel()
    }
}
