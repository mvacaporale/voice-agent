package com.voiceagent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * State machine for hands-free conversation mode.
 *
 * State transitions:
 * ```
 * ┌───────┐  Start   ┌───────────┐  Speech   ┌───────────┐
 * │ Idle  │─────────▶│ Listening │─────────▶│ Recording │
 * └───────┘          └───────────┘          └─────┬─────┘
 *     ▲                    ▲                      │ Silence
 *     │ Stop               │ Playback             ▼
 *     │                    │ Complete      ┌────────────┐
 *     │              ┌─────┴─────┐         │ Processing │
 *     │              │ Speaking  │◀────────┴────────────┘
 *     │              └───────────┘         Response
 *     └──────────────────────────────────────────────────
 * ```
 */
class ConversationStateMachine {

    /**
     * Conversation states.
     */
    enum class State {
        /** Conversation not active */
        IDLE,
        /** Listening for speech to start */
        LISTENING,
        /** Recording user speech */
        RECORDING,
        /** Processing the recorded utterance */
        PROCESSING,
        /** Playing back TTS response */
        SPEAKING
    }

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    val currentState: State
        get() = _state.value

    val isActive: Boolean
        get() = _state.value != State.IDLE

    /**
     * Start the conversation (enter listening mode).
     */
    fun start() {
        if (_state.value == State.IDLE) {
            _state.value = State.LISTENING
        }
    }

    /**
     * Stop the conversation (return to idle).
     */
    fun stop() {
        _state.value = State.IDLE
    }

    /**
     * Signal that speech has been detected.
     */
    fun onSpeechDetected() {
        if (_state.value == State.LISTENING) {
            _state.value = State.RECORDING
        }
    }

    /**
     * Signal that speech has ended (silence detected).
     */
    fun onSpeechEnded() {
        if (_state.value == State.RECORDING) {
            _state.value = State.PROCESSING
        }
    }

    /**
     * Signal that response has been received and TTS is playing.
     */
    fun onResponseReceived() {
        if (_state.value == State.PROCESSING) {
            _state.value = State.SPEAKING
        }
    }

    /**
     * Signal that TTS playback has completed.
     */
    fun onPlaybackComplete() {
        if (_state.value == State.SPEAKING) {
            _state.value = State.LISTENING
        }
    }

    /**
     * Signal barge-in (user started speaking during playback).
     * Interrupts playback and starts recording.
     */
    fun onBargeIn() {
        if (_state.value == State.SPEAKING) {
            _state.value = State.RECORDING
        }
    }

    /**
     * Handle error - return to listening state.
     */
    fun onError() {
        if (_state.value != State.IDLE) {
            _state.value = State.LISTENING
        }
    }
}
