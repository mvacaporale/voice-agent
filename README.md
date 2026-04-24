# Voice Agent

A voice-enabled conversational AI agent powered by Claude, with speech-to-text (Google Cloud) and text-to-speech (ElevenLabs) capabilities.

## Features

- Real-time voice conversations with Claude
- Native Android app with background recording support
- WebSocket for low-latency streaming
- Session persistence for conversation continuity
- JWT authentication

## Requirements

- Python 3.11+
- Google Cloud account (for Speech-to-Text)
- Anthropic API key (for Claude)
- ElevenLabs API key (for TTS)
- Android Studio (for mobile app)

## Quick Start

### 1. Clone and Install Dependencies

```bash
cd voice-agent
uv sync
```

### 2. Configure Environment

```bash
cp .env.example .env
# Edit .env with your API keys
```

### 3. Run Backend

```bash
uv run python -m uvicorn backend.main:app --reload --port 8080
```

### 4. Test with Web Client

Open `web-client/index.html` in a browser (desktop only).

### 5. Build Android App

Open `android/` in Android Studio and run on device/emulator.

## Architecture

```
Client (Android/Web) → FastAPI Backend
                           ├── Google STT (speech → text)
                           ├── Claude Agent (conversation)
                           └── ElevenLabs TTS (text → speech)
```

## API Documentation

Once running, visit `http://localhost:8080/docs` for interactive API docs.

## Configuration

See `.env.example` for all configuration options.

Key settings:
- `ANTHROPIC_API_KEY`: Your Claude API key
- `ELEVENLABS_API_KEY`: Your ElevenLabs API key
- `JWT_SECRET`: Secret for authentication tokens
- `SESSION_STORE_TYPE`: `memory` (default) or `firestore`

## Mobile App

The Android app uses a foreground service to enable voice recording even when:
- The screen is locked
- The app is in the background

This is required because web browsers cannot maintain microphone access in these scenarios.

## License

MIT
