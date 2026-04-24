package com.voiceagent

/**
 * Application configuration constants.
 */
object Config {
    // Server configuration - update for production
    const val DEFAULT_SERVER_URL = "https://voice-agent-526741643129.us-central1.run.app"

    // Audio configuration
    const val SAMPLE_RATE = 16000
    const val CHANNEL_CONFIG = android.media.AudioFormat.CHANNEL_IN_MONO
    const val AUDIO_FORMAT = android.media.AudioFormat.ENCODING_PCM_16BIT

    // WebSocket
    const val WS_RECONNECT_DELAY_MS = 3000L

    // Notification
    const val NOTIFICATION_CHANNEL_ID = "voice_recording"
    const val NOTIFICATION_ID = 1001

    // Preferences
    const val PREFS_NAME = "voice_agent_prefs"
    const val PREF_SERVER_URL = "server_url"
    const val PREF_AUTH_TOKEN = "auth_token"
    const val PREF_SESSION_ID = "session_id"
}
