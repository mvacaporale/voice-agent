package com.voiceagent

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * WebSocket client for real-time communication with the voice agent backend.
 */
class WebSocketClient(
    private val serverUrl: String,
    private val authToken: String?,
    private val sessionId: String?
) {
    companion object {
        private const val TAG = "WebSocketClient"
    }

    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .pingInterval(30, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null

    // Channels for events
    private val _messages = Channel<WebSocketMessage>(Channel.BUFFERED)
    val messages: Flow<WebSocketMessage> = _messages.receiveAsFlow()

    private val _connectionState = Channel<ConnectionState>(Channel.CONFLATED)
    val connectionState: Flow<ConnectionState> = _connectionState.receiveAsFlow()

    /**
     * Connect to the WebSocket server.
     */
    fun connect() {
        val wsUrl = buildString {
            append(serverUrl.replace("http", "ws"))
            append("/ws/conversation")
            append("?")
            authToken?.let { append("token=$it&") }
            sessionId?.let { append("session_id=$it&") }
        }.trimEnd('&', '?')

        Log.d(TAG, "Connecting to: $wsUrl")

        val request = Request.Builder()
            .url(wsUrl)
            .build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(TAG, "WebSocket connected")
                _connectionState.trySend(ConnectionState.Connected)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                Log.d(TAG, "Received: $text")
                try {
                    val json = gson.fromJson(text, JsonObject::class.java)
                    val type = json.get("type")?.asString ?: return

                    val message = when (type) {
                        "session" -> WebSocketMessage.Session(
                            sessionId = json.get("session_id")?.asString ?: ""
                        )
                        "transcript" -> WebSocketMessage.Transcript(
                            text = json.get("data")?.asString ?: ""
                        )
                        "response" -> WebSocketMessage.Response(
                            text = json.get("data")?.asString ?: "",
                            audio = json.get("audio")?.asString
                        )
                        "error" -> WebSocketMessage.Error(
                            message = json.get("message")?.asString ?: "Unknown error"
                        )
                        else -> null
                    }

                    message?.let { _messages.trySend(it) }

                } catch (e: Exception) {
                    Log.e(TAG, "Error parsing message", e)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WebSocket closing: $code $reason")
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WebSocket closed: $code $reason")
                _connectionState.trySend(ConnectionState.Disconnected(reason))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val errorMsg = when {
                    t.message?.contains("software caused connection abort", ignoreCase = true) == true ->
                        "Connection aborted - check network/server status"
                    t.message?.contains("timeout", ignoreCase = true) == true ->
                        "Connection timed out"
                    t.message?.contains("SSL", ignoreCase = true) == true ||
                    t.message?.contains("certificate", ignoreCase = true) == true ->
                        "SSL/Certificate error"
                    t.message?.contains("Unable to resolve host", ignoreCase = true) == true ->
                        "Cannot reach server - check network"
                    else -> t.message ?: "Unknown error"
                }
                Log.e(TAG, "WebSocket failure: $errorMsg", t)
                _connectionState.trySend(ConnectionState.Error(errorMsg))
            }
        })
    }

    /**
     * Send text message to the server.
     */
    fun sendText(text: String) {
        val json = gson.toJson(mapOf("type" to "text", "data" to text))
        Log.d(TAG, "Sending text: $json")
        webSocket?.send(json)
    }

    /**
     * Send audio data (base64 encoded) to the server.
     */
    fun sendAudio(base64Audio: String) {
        val json = gson.toJson(mapOf("type" to "audio", "data" to base64Audio))
        Log.d(TAG, "Sending audio: ${base64Audio.length} chars")
        webSocket?.send(json)
    }

    /**
     * Close the WebSocket connection.
     */
    fun disconnect() {
        webSocket?.close(1000, "User disconnected")
        webSocket = null
    }

    /**
     * Check if connected.
     */
    fun isConnected(): Boolean {
        return webSocket != null
    }
}

/**
 * WebSocket connection states.
 */
sealed class ConnectionState {
    object Connected : ConnectionState()
    data class Disconnected(val reason: String = "") : ConnectionState()
    data class Error(val message: String) : ConnectionState()
}

/**
 * WebSocket message types.
 */
sealed class WebSocketMessage {
    data class Session(val sessionId: String) : WebSocketMessage()
    data class Transcript(val text: String) : WebSocketMessage()
    data class Response(val text: String, val audio: String?) : WebSocketMessage()
    data class Error(val message: String) : WebSocketMessage()
}
