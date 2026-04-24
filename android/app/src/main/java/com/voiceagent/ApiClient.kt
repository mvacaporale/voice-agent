package com.voiceagent

import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * REST API client for the voice agent backend.
 * Handles authentication and conversation endpoints.
 */
class ApiClient(private val serverUrl: String) {

    companion object {
        private const val TAG = "ApiClient"
    }

    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private var authToken: String? = null

    /**
     * Get authentication token.
     */
    suspend fun authenticate(username: String, password: String): TokenResponse {
        return withContext(Dispatchers.IO) {
            val body = gson.toJson(TokenRequest(username, password))
                .toRequestBody("application/json".toMediaType())

            val request = Request.Builder()
                .url("$serverUrl/api/token")
                .post(body)
                .build()

            val response = client.newCall(request).execute()

            if (!response.isSuccessful) {
                throw ApiException("Authentication failed: ${response.code}")
            }

            val tokenResponse = gson.fromJson(
                response.body?.string(),
                TokenResponse::class.java
            )

            authToken = tokenResponse.accessToken
            Log.d(TAG, "Authenticated successfully")

            tokenResponse
        }
    }

    /**
     * Send text message and get response.
     */
    suspend fun sendText(
        text: String,
        sessionId: String? = null
    ): ConversationResponse {
        return withContext(Dispatchers.IO) {
            val body = gson.toJson(
                ConversationTextRequest(text, sessionId)
            ).toRequestBody("application/json".toMediaType())

            val request = Request.Builder()
                .url("$serverUrl/api/conversation/text")
                .header("Authorization", "Bearer ${authToken ?: throw ApiException("Not authenticated")}")
                .post(body)
                .build()

            val response = client.newCall(request).execute()

            if (!response.isSuccessful) {
                throw ApiException("Request failed: ${response.code}")
            }

            gson.fromJson(
                response.body?.string(),
                ConversationResponse::class.java
            )
        }
    }

    /**
     * Health check.
     */
    suspend fun healthCheck(): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("$serverUrl/health")
                    .get()
                    .build()

                val response = client.newCall(request).execute()
                response.isSuccessful
            } catch (e: Exception) {
                Log.e(TAG, "Health check failed", e)
                false
            }
        }
    }

    /**
     * Set auth token (e.g., from saved preferences).
     */
    fun setAuthToken(token: String) {
        authToken = token
    }

    /**
     * Get current auth token.
     */
    fun getAuthToken(): String? = authToken

    /**
     * Clear auth token.
     */
    fun clearAuth() {
        authToken = null
    }
}

// Request/Response models

data class TokenRequest(
    val username: String,
    val password: String
)

data class TokenResponse(
    @SerializedName("access_token")
    val accessToken: String,
    @SerializedName("token_type")
    val tokenType: String,
    @SerializedName("expires_in")
    val expiresIn: Int
)

data class ConversationTextRequest(
    val text: String,
    @SerializedName("session_id")
    val sessionId: String?
)

data class ConversationResponse(
    @SerializedName("session_id")
    val sessionId: String,
    val transcript: String,
    @SerializedName("response_text")
    val responseText: String,
    @SerializedName("audio_base64")
    val audioBase64: String?
)

class ApiException(message: String) : Exception(message)
