# Voice Agent - Claude Code Instructions

Voice-enabled conversational agent using Claude, Google Cloud Speech-to-Text, and ElevenLabs TTS.

## Architecture Overview

```
┌─────────────────┐     ┌──────────────────────────────────────┐
│  Android App    │────▶│           FastAPI Backend            │
│  (Kotlin)       │◀────│                                      │
└─────────────────┘     │  ┌─────────┐  ┌─────────┐  ┌──────┐ │
                        │  │   STT   │  │  Agent  │  │  TTS │ │
┌─────────────────┐     │  │ Google  │  │ Claude  │  │ 11L  │ │
│   Web Client    │────▶│  │ Speech  │  │  ADK    │  │ abs  │ │
│  (HTML/JS)      │◀────│  └─────────┘  └─────────┘  └──────┘ │
└─────────────────┘     └──────────────────────────────────────┘
```

### Components

1. **Backend** (`backend/`)
   - `main.py`: FastAPI app with REST and WebSocket endpoints
   - `config.py`: Pydantic Settings configuration
   - `models.py`: Request/response schemas
   - `services/stt.py`: Google Cloud Speech-to-Text
   - `services/tts.py`: ElevenLabs Text-to-Speech
   - `services/agent.py`: Google ADK with Claude via LiteLLM
   - `services/session.py`: Session management (memory/Firestore)
   - `middleware/auth.py`: JWT authentication

2. **Android App** (`android/`)
   - Native Kotlin app with foreground service
   - Supports recording with screen locked
   - Uses WebSocket for real-time communication

3. **Web Client** (`web-client/`)
   - Simple HTML/JS for desktop testing
   - Does NOT work with locked screen on mobile

## Environment Variables

Required variables (see `.env.example`):

| Variable | Description |
|----------|-------------|
| `ANTHROPIC_API_KEY` | Claude API key |
| `ELEVENLABS_API_KEY` | ElevenLabs API key |
| `ELEVENLABS_VOICE_ID` | Voice ID (default: Rachel) |
| `JWT_SECRET` | Secret for JWT tokens |
| `GOOGLE_PROJECT_ID` | Google Cloud project |

Optional:
- `SESSION_STORE_TYPE`: `memory` (default) or `firestore`
- `DEBUG`: Enable debug mode

## Common Commands

### Local Development

```bash
# Install dependencies
uv sync

# Run backend locally
uv run python -m uvicorn backend.main:app --reload --port 8080

# Or run directly
uv run python -m backend.main
```

### Docker

```bash
# Build image
docker build -t voice-agent .

# Run container
docker run -p 8080:8080 --env-file .env voice-agent
```

### Android

Open `android/` folder in Android Studio and build/run.

For development with local backend:
- Emulator: Use `http://10.0.2.2:8080`
- Physical device: Use your computer's local IP

## API Endpoints

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/health` | GET | Health check |
| `/api/token` | POST | Get JWT token |
| `/api/conversation` | POST | Voice/text conversation (multipart) |
| `/api/conversation/text` | POST | Text-only conversation (JSON) |
| `/ws/conversation` | WS | Real-time voice streaming |

### WebSocket Protocol

**Send:**
```json
{"type": "text", "data": "Hello"}
{"type": "audio", "data": "<base64-audio>"}
```

**Receive:**
```json
{"type": "session", "session_id": "..."}
{"type": "transcript", "data": "..."}
{"type": "response", "data": "...", "audio": "<base64>"}
```

## Audio Formats

- **Recording**: LINEAR16, 16kHz, mono (for Google STT)
- **Playback**: MP3 (from ElevenLabs)

## Development Notes

### Agent Service

Two implementations available:
1. `AgentService`: Uses Google ADK with Claude via LiteLLM
2. `SimpleAgentService`: Direct Anthropic SDK (fallback)

The service auto-selects based on availability.

### Foreground Service (Android)

Required for screen-locked recording on Android. The service:
- Shows persistent notification while recording
- Uses `FOREGROUND_SERVICE_TYPE_MICROPHONE`
- Must be started while app is visible (Android 14+)

### Web Client Limitations

The web client works for desktop testing but cannot record audio when:
- Browser tab is in background
- Screen is locked (mobile)
- Device is in sleep mode

Use the native Android app for mobile use cases.

## Testing

```bash
# Run tests
uv run pytest

# Test with debug logging
uv run pytest -v --log-cli-level=DEBUG
```

## Deployment (Cloud Run)

```bash
# Deploy to Cloud Run
gcloud run deploy voice-agent \
  --source . \
  --platform managed \
  --region us-central1 \
  --allow-unauthenticated \
  --memory 512Mi \
  --timeout 300 \
  --set-env-vars "ANTHROPIC_API_KEY=$ANTHROPIC_API_KEY,ELEVENLABS_API_KEY=$ELEVENLABS_API_KEY,JWT_SECRET=$JWT_SECRET"
```
