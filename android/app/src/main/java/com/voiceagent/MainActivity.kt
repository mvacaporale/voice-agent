package com.voiceagent

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.textfield.TextInputEditText
import com.voiceagent.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Main activity for the Voice Agent app.
 *
 * Handles:
 * - Permission requests (microphone, notifications)
 * - WebSocket connection management
 * - Hands-free voice conversation via foreground service
 * - Text input
 * - Audio playback
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
        private const val PROCESSING_TIMEOUT_MS = 30000L // 30 seconds
    }

    private lateinit var binding: ActivityMainBinding

    // Services
    private var voiceService: VoiceForegroundService? = null
    private var serviceBound = false
    private var wsClient: WebSocketClient? = null
    private lateinit var audioPlayer: AudioPlayer

    // State
    private var sessionId: String? = null
    private var isConnected = false
    private var isProcessing = false

    // Coroutine jobs
    private var connectionJob: Job? = null
    private var messageJob: Job? = null
    private var conversationStateJob: Job? = null
    private var utteranceJob: Job? = null
    private var bargeInJob: Job? = null
    private var processingTimeoutJob: Job? = null

    // Service connection
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as VoiceForegroundService.LocalBinder
            voiceService = localBinder.getService()
            serviceBound = true
            observeServiceState()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            voiceService = null
            serviceBound = false
        }
    }

    // Permission launcher
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val micGranted = permissions[Manifest.permission.RECORD_AUDIO] == true
        val notificationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions[Manifest.permission.POST_NOTIFICATIONS] == true
        } else true

        if (micGranted) {
            Log.d(TAG, "Microphone permission granted")
            if (!notificationGranted) {
                Toast.makeText(this, "Notification permission denied - service may not work in background", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, R.string.error_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        audioPlayer = AudioPlayer(this)

        // Set up playback completion callback for conversation flow
        audioPlayer.setOnPlaybackCompleteListener {
            voiceService?.onPlaybackCompleted()
        }

        setupUI()
        checkPermissions()
        showConnectionDialog()
    }

    override fun onStart() {
        super.onStart()
        // Bind to the foreground service
        Intent(this, VoiceForegroundService::class.java).also { intent ->
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    override fun onStop() {
        super.onStop()
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        audioPlayer.release()
        wsClient?.disconnect()
    }

    private fun setupUI() {
        // Conversation button - Start/Stop hands-free conversation
        binding.conversationButton.setOnClickListener {
            if (!isConnected) {
                Toast.makeText(this, R.string.error_not_connected, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            if (!hasPermissions()) {
                checkPermissions()
                return@setOnClickListener
            }

            val service = voiceService ?: return@setOnClickListener

            if (service.isHandsFreeActive.value) {
                stopConversation()
            } else {
                startConversation()
            }
        }

        // Send button
        binding.sendButton.setOnClickListener {
            sendTextMessage()
        }

        // Text input - send on enter
        binding.textInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                sendTextMessage()
                true
            } else false
        }
    }

    private fun checkPermissions() {
        val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val permissionsToRequest = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (permissionsToRequest.isNotEmpty()) {
            permissionLauncher.launch(permissionsToRequest.toTypedArray())
        }
    }

    private fun hasPermissions(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun showConnectionDialog() {
        // Create a simple dialog for server URL input
        val input = TextInputEditText(this).apply {
            hint = getString(R.string.hint_server_url)
            setText(Config.DEFAULT_SERVER_URL)
            setPadding(48, 32, 48, 32)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.app_name)
            .setView(input)
            .setPositiveButton(R.string.btn_connect) { _, _ ->
                val serverUrl = input.text?.toString()?.trim() ?: Config.DEFAULT_SERVER_URL
                connectToServer(serverUrl)
            }
            .setCancelable(false)
            .show()
    }

    private fun connectToServer(serverUrl: String) {
        updateStatus(getString(R.string.status_connecting), false)

        // Get auth token first (using simple hardcoded credentials for development)
        lifecycleScope.launch {
            try {
                Log.d(TAG, "Connecting to server: $serverUrl")
                val apiClient = ApiClient(serverUrl)

                Log.d(TAG, "Requesting auth token...")
                val tokenResponse = apiClient.authenticate("user", "password")
                Log.d(TAG, "Got auth token: ${tokenResponse.accessToken.take(20)}...")

                // Connect WebSocket
                Log.d(TAG, "Creating WebSocket client...")
                wsClient = WebSocketClient(
                    serverUrl = serverUrl,
                    authToken = tokenResponse.accessToken,
                    sessionId = sessionId
                )

                observeWebSocket()
                Log.d(TAG, "Connecting WebSocket...")
                wsClient?.connect()

            } catch (e: Exception) {
                Log.e(TAG, "Connection failed: ${e.javaClass.simpleName}", e)
                updateStatus(getString(R.string.error_connection_failed), false)
                val errorMsg = when {
                    e.message?.contains("software caused connection abort", ignoreCase = true) == true ->
                        "Connection aborted. Check your network connection."
                    e.message?.contains("timeout", ignoreCase = true) == true ->
                        "Connection timed out. Server may be unreachable."
                    e.message?.contains("SSL", ignoreCase = true) == true ||
                    e.message?.contains("certificate", ignoreCase = true) == true ->
                        "SSL/Certificate error. Check server configuration."
                    else -> "Connection failed: ${e.message}"
                }
                Toast.makeText(this@MainActivity, errorMsg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun observeWebSocket() {
        connectionJob?.cancel()
        messageJob?.cancel()

        connectionJob = lifecycleScope.launch {
            wsClient?.connectionState?.collectLatest { state ->
                when (state) {
                    is ConnectionState.Connected -> {
                        isConnected = true
                        updateStatus(getString(R.string.status_connected), true)
                        enableControls(true)
                    }
                    is ConnectionState.Disconnected -> {
                        isConnected = false
                        updateStatus(getString(R.string.status_disconnected), false)
                        enableControls(false)
                        // Stop conversation if disconnected
                        stopConversation()
                    }
                    is ConnectionState.Error -> {
                        isConnected = false
                        updateStatus("Error: ${state.message}", false)
                        enableControls(false)
                        stopConversation()
                    }
                }
            }
        }

        messageJob = lifecycleScope.launch {
            wsClient?.messages?.collectLatest { message ->
                handleWebSocketMessage(message)
            }
        }
    }

    private fun handleWebSocketMessage(message: WebSocketMessage) {
        when (message) {
            is WebSocketMessage.Session -> {
                sessionId = message.sessionId
                Log.d(TAG, "Session ID: $sessionId")
            }
            is WebSocketMessage.Transcript -> {
                addMessage("user", message.text)
                setStatusMessage(getString(R.string.status_processing))
                startProcessingTimeout()
            }
            is WebSocketMessage.Response -> {
                cancelProcessingTimeout()
                isProcessing = false
                addMessage("assistant", message.text)
                setStatusMessage("")

                // Play audio response
                message.audio?.let { audio ->
                    lifecycleScope.launch {
                        try {
                            setStatusMessage(getString(R.string.status_speaking))
                            voiceService?.onPlaybackStarted()
                            audioPlayer.playBase64Audio(audio)
                            setStatusMessage("")
                            // onPlaybackCompleted is called via the listener set in onCreate
                        } catch (e: Exception) {
                            Log.e(TAG, "Audio playback error", e)
                            voiceService?.onPlaybackCompleted()
                        }
                    }
                } ?: run {
                    // No audio, resume listening immediately
                    voiceService?.onPlaybackCompleted()
                }
            }
            is WebSocketMessage.Error -> {
                cancelProcessingTimeout()
                isProcessing = false
                Log.e(TAG, "Server error: ${message.message}")
                setStatusMessage("")
                Toast.makeText(this, message.message, Toast.LENGTH_LONG).show()
                // Return to listening state on error
                voiceService?.stateMachine?.onError()
            }
        }
    }

    private fun observeServiceState() {
        conversationStateJob?.cancel()
        utteranceJob?.cancel()
        bargeInJob?.cancel()

        // Observe conversation state for UI updates
        conversationStateJob = lifecycleScope.launch {
            voiceService?.stateMachine?.state?.collectLatest { state ->
                updateConversationUI(state)
            }
        }

        // Observe utterances and send to server
        utteranceJob = lifecycleScope.launch {
            voiceService?.utterances?.collectLatest { audioData ->
                Log.d(TAG, "Got utterance: ${audioData.size} bytes")
                wsClient?.sendAudio(audioData.toBase64())
                setStatusMessage(getString(R.string.status_processing))
                startProcessingTimeout()
            }
        }

        // Observe barge-in events to interrupt playback
        bargeInJob = lifecycleScope.launch {
            voiceService?.bargeInDetected?.collectLatest {
                Log.d(TAG, "Barge-in detected, interrupting playback")
                audioPlayer.interrupt()
            }
        }

        // Observe hands-free active state for button updates
        lifecycleScope.launch {
            voiceService?.isHandsFreeActive?.collectLatest { isActive ->
                updateConversationButton(isActive)
            }
        }
    }

    private fun startConversation() {
        Log.d(TAG, "Starting conversation")
        VoiceForegroundService.startHandsFree(this)
    }

    private fun stopConversation() {
        Log.d(TAG, "Stopping conversation")
        VoiceForegroundService.stopHandsFree(this)
        audioPlayer.stop()
    }

    private fun sendTextMessage() {
        val text = binding.textInput.text?.toString()?.trim() ?: return
        if (text.isEmpty()) return

        addMessage("user", text)
        wsClient?.sendText(text)
        binding.textInput.text?.clear()
        setStatusMessage(getString(R.string.status_processing))
        startProcessingTimeout()
    }

    private fun updateStatus(text: String, connected: Boolean) {
        binding.statusText.text = text
        binding.statusDot.setBackgroundResource(
            if (connected) R.drawable.status_dot_connected
            else R.drawable.status_dot_disconnected
        )
    }

    private fun enableControls(enabled: Boolean) {
        binding.textInput.isEnabled = enabled
        binding.sendButton.isEnabled = enabled
        binding.conversationButton.isEnabled = enabled
    }

    private fun updateConversationButton(isActive: Boolean) {
        if (isActive) {
            binding.conversationButton.setText(R.string.btn_stop_conversation)
            binding.conversationButton.setBackgroundColor(
                ContextCompat.getColor(this, R.color.recording)
            )
        } else {
            binding.conversationButton.setText(R.string.btn_start_conversation)
            binding.conversationButton.setBackgroundColor(
                ContextCompat.getColor(this, R.color.primary)
            )
        }
    }

    private fun updateConversationUI(state: ConversationStateMachine.State) {
        val stateText = when (state) {
            ConversationStateMachine.State.IDLE -> ""
            ConversationStateMachine.State.LISTENING -> getString(R.string.status_listening)
            ConversationStateMachine.State.RECORDING -> getString(R.string.status_recording)
            ConversationStateMachine.State.PROCESSING -> getString(R.string.status_processing)
            ConversationStateMachine.State.SPEAKING -> getString(R.string.status_speaking)
        }

        // Update state indicator
        binding.stateIndicator.text = stateText
        binding.stateIndicator.visibility = if (stateText.isEmpty()) View.GONE else View.VISIBLE

        // Update state indicator color
        val indicatorColor = when (state) {
            ConversationStateMachine.State.IDLE -> R.color.text_secondary
            ConversationStateMachine.State.LISTENING -> R.color.listening
            ConversationStateMachine.State.RECORDING -> R.color.recording
            ConversationStateMachine.State.PROCESSING -> R.color.processing
            ConversationStateMachine.State.SPEAKING -> R.color.speaking
        }
        binding.stateIndicator.setTextColor(ContextCompat.getColor(this, indicatorColor))
    }

    private fun setStatusMessage(text: String) {
        binding.statusMessage.text = text
        binding.statusMessage.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun startProcessingTimeout() {
        cancelProcessingTimeout()
        isProcessing = true
        processingTimeoutJob = lifecycleScope.launch {
            delay(PROCESSING_TIMEOUT_MS)
            if (isProcessing) {
                isProcessing = false
                Log.e(TAG, "Processing timeout after ${PROCESSING_TIMEOUT_MS}ms")
                setStatusMessage("")
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.error_processing_timeout),
                    Toast.LENGTH_LONG
                ).show()
                voiceService?.stateMachine?.onError()
            }
        }
    }

    private fun cancelProcessingTimeout() {
        processingTimeoutJob?.cancel()
        processingTimeoutJob = null
    }

    private fun addMessage(role: String, content: String) {
        val messageView = TextView(this).apply {
            text = content
            setPadding(32, 24, 32, 24)
            setBackgroundResource(
                if (role == "user") R.drawable.message_user_background
                else R.drawable.transcript_background
            )
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(
                    if (role == "user") 100 else 0,
                    0,
                    if (role == "user") 0 else 100,
                    24
                )
            }
            layoutParams = params
        }

        binding.transcriptContainer.addView(messageView)

        // Scroll to bottom
        binding.transcriptScroll.post {
            binding.transcriptScroll.fullScroll(View.FOCUS_DOWN)
        }
    }
}
