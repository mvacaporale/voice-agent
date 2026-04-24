package com.voiceagent

import android.util.Log
import kotlin.math.sqrt

/**
 * Voice Activity Detector (VAD) using amplitude-based detection.
 *
 * Detects speech start and end based on audio energy levels.
 * Uses RMS (Root Mean Square) of audio samples to determine energy.
 *
 * Parameters tuned for:
 * - Sample rate: 16kHz
 * - Frame size: ~30ms (480 samples at 16kHz)
 * - Speech start: 3 consecutive frames above threshold
 * - Speech end: 1 second of silence (33 frames at 30ms)
 */
class VoiceActivityDetector(
    /** RMS threshold for speech detection (0.0 - 1.0 normalized) */
    private var speechThreshold: Float = 0.02f,
    /** Number of consecutive frames above threshold to detect speech start */
    private val speechStartFrames: Int = 3,
    /** Number of consecutive frames below threshold to detect speech end (~1 second) */
    private val speechEndFrames: Int = 33,
    /** Enable auto-calibration of noise floor */
    private val autoCalibrate: Boolean = true
) {

    companion object {
        private const val TAG = "VoiceActivityDetector"

        // Calibration settings
        private const val CALIBRATION_FRAMES = 30 // ~1 second of audio
        private const val NOISE_FLOOR_MULTIPLIER = 2.5f // Threshold = noise floor * multiplier
        private const val MIN_THRESHOLD = 0.01f
        private const val MAX_THRESHOLD = 0.1f
    }

    /**
     * VAD state.
     */
    enum class State {
        /** Waiting for speech to start */
        SILENCE,
        /** Speech is being detected */
        SPEECH
    }

    /**
     * Callback interface for VAD events.
     */
    interface Callback {
        /** Called when speech starts */
        fun onSpeechStart()

        /** Called when speech ends */
        fun onSpeechEnd()
    }

    private var state = State.SILENCE
    private var callback: Callback? = null

    // Frame counters
    private var consecutiveSpeechFrames = 0
    private var consecutiveSilenceFrames = 0

    // Calibration
    private var isCalibrating = autoCalibrate
    private var calibrationFrameCount = 0
    private var calibrationEnergySum = 0f

    /**
     * Set the callback for VAD events.
     */
    fun setCallback(callback: Callback?) {
        this.callback = callback
    }

    /**
     * Reset the VAD state.
     */
    fun reset() {
        state = State.SILENCE
        consecutiveSpeechFrames = 0
        consecutiveSilenceFrames = 0

        if (autoCalibrate) {
            isCalibrating = true
            calibrationFrameCount = 0
            calibrationEnergySum = 0f
        }
    }

    /**
     * Process an audio frame and detect voice activity.
     *
     * @param audioData Raw PCM audio data (16-bit signed, little-endian)
     * @return true if speech is currently detected
     */
    fun processFrame(audioData: ByteArray): Boolean {
        val energy = calculateRMS(audioData)

        // Handle calibration
        if (isCalibrating) {
            calibrationEnergySum += energy
            calibrationFrameCount++

            if (calibrationFrameCount >= CALIBRATION_FRAMES) {
                val noiseFloor = calibrationEnergySum / calibrationFrameCount
                speechThreshold = (noiseFloor * NOISE_FLOOR_MULTIPLIER)
                    .coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
                isCalibrating = false
                Log.d(TAG, "Calibrated: noise floor=$noiseFloor, threshold=$speechThreshold")
            }
            return false
        }

        val isSpeech = energy > speechThreshold

        when (state) {
            State.SILENCE -> {
                if (isSpeech) {
                    consecutiveSpeechFrames++
                    if (consecutiveSpeechFrames >= speechStartFrames) {
                        state = State.SPEECH
                        consecutiveSilenceFrames = 0
                        Log.d(TAG, "Speech started (energy=$energy)")
                        callback?.onSpeechStart()
                    }
                } else {
                    consecutiveSpeechFrames = 0
                }
            }

            State.SPEECH -> {
                if (!isSpeech) {
                    consecutiveSilenceFrames++
                    if (consecutiveSilenceFrames >= speechEndFrames) {
                        state = State.SILENCE
                        consecutiveSpeechFrames = 0
                        Log.d(TAG, "Speech ended (silence frames=$consecutiveSilenceFrames)")
                        callback?.onSpeechEnd()
                    }
                } else {
                    consecutiveSilenceFrames = 0
                }
            }
        }

        return state == State.SPEECH
    }

    /**
     * Calculate RMS (Root Mean Square) energy of audio samples.
     * Audio is expected to be 16-bit signed PCM, little-endian.
     */
    private fun calculateRMS(audioData: ByteArray): Float {
        if (audioData.isEmpty()) return 0f

        var sumSquares = 0.0
        val numSamples = audioData.size / 2 // 16-bit = 2 bytes per sample

        for (i in 0 until numSamples) {
            val index = i * 2
            // Convert bytes to 16-bit signed sample (little-endian)
            val sample = (audioData[index].toInt() and 0xFF) or
                    (audioData[index + 1].toInt() shl 8)
            // Normalize to -1.0 to 1.0 range
            val normalized = sample / 32768.0
            sumSquares += normalized * normalized
        }

        return sqrt(sumSquares / numSamples).toFloat()
    }

    /**
     * Get current VAD state.
     */
    fun getState(): State = state

    /**
     * Check if currently detecting speech.
     */
    fun isSpeechDetected(): Boolean = state == State.SPEECH

    /**
     * Manually set the speech threshold (disables auto-calibration for this value).
     */
    fun setThreshold(threshold: Float) {
        speechThreshold = threshold.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
    }

    /**
     * Get current speech threshold.
     */
    fun getThreshold(): Float = speechThreshold
}
